package com.quant.finance.decision.autotrade;

import com.quant.finance.decision.client.ExecutionEngineClient;
import feign.Request;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * The US stock market's sessions, from IB through ExecutionEngine ({@code GET /api/v1/market-data/hours} for
 * {@link #REFERENCE}), so holidays and half-days are known. Kept for {@link #KEEP}; when ExecutionEngine can't answer,
 * weekdays 09:30–16:00 (regular) and 04:00–20:00 (extended) New York time stand in, asked again after
 * {@link #RETRY}.
 */
@Component
@Slf4j
public class MarketCalendar {

    /** One session: start inclusive, end exclusive. */
    public record Window(Instant start, Instant end) {
        public boolean contains(Instant time) {
            return !time.isBefore(start) && time.isBefore(end);
        }
    }

    /** {@code fromIb}: false while the weekday stand-in is used. */
    public record Sessions(List<Window> regular, List<Window> extended, boolean fromIb) {}

    public static final ZoneId NEW_YORK = ZoneId.of("America/New_York");
    /** Every symbol traded is a US stock: one liquid ETF's calendar is the market's. */
    static final String REFERENCE = "SPY";

    static final Duration KEEP = Duration.ofHours(6);
    static final Duration RETRY = Duration.ofMinutes(10);
    private static final Request.Options TIMEOUTS =
            new Request.Options(3, TimeUnit.SECONDS, 20, TimeUnit.SECONDS, true);

    private final ExecutionEngineClient client;
    private final Clock clock;
    private volatile Sessions cached;
    private volatile Instant validUntil = Instant.EPOCH;
    private final AtomicBoolean refreshing = new AtomicBoolean();
    /** Where {@link #regularOpen} asks ExecutionEngine when the calendar is missing or old (tests run it inline). */
    Executor background = ForkJoinPool.commonPool();

    MarketCalendar(ExecutionEngineClient client, Clock clock) {
        this.client = client;
        this.clock = clock;
    }

    public Sessions sessions() {
        Instant now = clock.instant();
        Sessions current = cached;
        if (current != null && now.isBefore(validUntil) && covers(current, now)) {
            return current;
        }
        synchronized (this) {
            if (cached != null && now.isBefore(validUntil) && covers(cached, now)) {
                return cached;
            }
            try {
                ExecutionEngineClient.MarketHours hours = client.hours(REFERENCE, TIMEOUTS);
                Sessions fromIb = new Sessions(windows(hours.regular()), windows(hours.extended()), true);
                if (fromIb.regular().isEmpty()) {
                    throw new IllegalStateException("IB listed no regular session for " + REFERENCE);
                }
                if (cached == null || !cached.fromIb()) {
                    log.info(
                            "Auto-trading: market hours from IB, next regular session {}",
                            fromIb.regular().get(0));
                }
                cached = fromIb;
                validUntil = now.plus(KEEP);
            } catch (RuntimeException e) {
                if (cached == null || cached.fromIb()) {
                    log.warn(
                            "Auto-trading: market hours not available from ExecutionEngine ({}); using weekdays"
                                    + " 09:30–16:00 New York until it answers",
                            e.getMessage());
                }
                cached = weekdays(now);
                validUntil = now.plus(RETRY);
            }
            return cached;
        }
    }

    /**
     * Whether the regular session is open at {@code time}, holidays and early closes included, without waiting for
     * ExecutionEngine (so a check under a lock can call it): a missing or old calendar is asked for in the background,
     * and until one that reaches {@code time} is known the answer is weekdays 09:30–16:00 New York.
     */
    public boolean regularOpen(Instant time) {
        Sessions current = cached;
        boolean usable = current != null && covers(current, time);
        if (!usable || !clock.instant().isBefore(validUntil)) {
            refreshInBackground();
        }
        Sessions sessions = usable ? current : weekdays(time);
        return sessions.regular().stream().anyMatch(w -> w.contains(time));
    }

    private void refreshInBackground() {
        if (!refreshing.compareAndSet(false, true)) {
            return;
        }
        try {
            background.execute(() -> {
                try {
                    sessions();
                } catch (RuntimeException e) {
                    log.warn("Auto-trading: market hours refresh failed: {}", e.getMessage());
                } finally {
                    refreshing.set(false);
                }
            });
        } catch (RuntimeException e) {
            refreshing.set(false);
            log.warn("Auto-trading: market hours refresh not started: {}", e.getMessage());
        }
    }

    /** The stand-in: weekdays around {@code now}, no holidays. */
    static Sessions weekdays(Instant now) {
        List<Window> regular = new ArrayList<>();
        List<Window> extended = new ArrayList<>();
        LocalDate today = now.atZone(NEW_YORK).toLocalDate();
        for (LocalDate day = today.minusDays(1); day.isBefore(today.plusDays(9)); day = day.plusDays(1)) {
            if (day.getDayOfWeek() == DayOfWeek.SATURDAY || day.getDayOfWeek() == DayOfWeek.SUNDAY) {
                continue;
            }
            regular.add(window(day, LocalTime.of(9, 30), LocalTime.of(16, 0)));
            extended.add(window(day, LocalTime.of(4, 0), LocalTime.of(20, 0)));
        }
        return new Sessions(List.copyOf(regular), List.copyOf(extended), false);
    }

    static Window window(LocalDate day, LocalTime start, LocalTime end) {
        return new Window(
                day.atTime(start).atZone(NEW_YORK).toInstant(),
                day.atTime(end).atZone(NEW_YORK).toInstant());
    }

    /** The calendar still lists a session after {@code now} (IB lists only the coming days). */
    private static boolean covers(Sessions sessions, Instant now) {
        return sessions.regular().stream().anyMatch(w -> w.end().isAfter(now));
    }

    private static List<Window> windows(List<ExecutionEngineClient.Session> sessions) {
        if (sessions == null) {
            return List.of();
        }
        return sessions.stream()
                .map(s -> new Window(Instant.parse(s.start()), Instant.parse(s.end())))
                .sorted(Comparator.comparing(Window::start))
                .toList();
    }
}
