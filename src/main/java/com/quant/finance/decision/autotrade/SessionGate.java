package com.quant.finance.decision.autotrade;

import com.quant.finance.decision.autotrade.MarketCalendar.Sessions;
import com.quant.finance.decision.autotrade.MarketCalendar.Window;
import com.quant.finance.decision.autotrade.TradingSession.Mode;
import com.quant.finance.decision.event.Events.AutoTradeSessionOpenedEvent;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/**
 * Decides whether a signal may go out now under the {@link TradingSession}: inside the window (the session less its
 * buffers), and, for intraday bars, only a bar that completed inside it, so nothing read overnight is sent at the open.
 * Counts the signals it holds back and announces each opening of the window with that count.
 */
@Component
@Slf4j
public class SessionGate {

    /** May the command go out; {@code outsideRth}: it goes out in pre-market or after-hours. */
    record Decision(boolean allowed, String reason, boolean outsideRth) {
        static Decision allow(boolean outsideRth) {
            return new Decision(true, null, outsideRth);
        }

        static Decision hold(String reason) {
            return new Decision(false, reason, false);
        }
    }

    /** For the status: is the window open, and its current or next span (null for ALWAYS). */
    public record Status(
            String mode,
            String session,
            boolean open,
            Instant windowStart,
            Instant windowEnd,
            boolean hoursFromIb,
            int heldSinceLastOpen) {}

    public static final DateTimeFormatter WHEN =
            DateTimeFormatter.ofPattern("EEE d MMM HH:mm 'ET'", Locale.ENGLISH).withZone(MarketCalendar.NEW_YORK);

    private final MarketCalendar calendar;
    private final Clock clock;
    private final ApplicationEventPublisher events;
    private final AtomicInteger held = new AtomicInteger();
    /** Whether the window was open at the last tick; null until the first tick (no announcement on startup). */
    private volatile Boolean wasOpen;

    SessionGate(MarketCalendar calendar, Clock clock, ApplicationEventPublisher events) {
        this.calendar = calendar;
        this.clock = clock;
        this.events = events;
    }

    Decision check(AutoTradeSettings settings, Flip flip) {
        TradingSession session = settings.tradingSession();
        if (session.mode() == Mode.ALWAYS) {
            return Decision.allow(false);
        }
        Instant now = clock.instant();
        Sessions sessions = calendar.sessions();
        List<Window> windows = windows(session, sessions);
        Optional<Window> open = windows.stream().filter(w -> w.contains(now)).findFirst();
        if (open.isEmpty()) {
            return Decision.hold("Outside the trading session (" + session.mode().label + ")"
                    + next(windows, now)
                            .map(w -> "; it opens " + WHEN.format(w.start()))
                            .orElse(""));
        }
        Instant closedAt = BarClock.closesAt(flip.barOpen(), flip.timeframe());
        if (intraday(flip) && closedAt.isBefore(open.get().start())) {
            return Decision.hold("The signal bar closed at " + WHEN.format(closedAt)
                    + ", before the session window opened: waiting for a fresh signal");
        }
        boolean outsideRth =
                session.mode() != Mode.REGULAR && sessions.regular().stream().noneMatch(w -> w.contains(now));
        return Decision.allow(outsideRth);
    }

    /** A signal was held back (and recorded as SKIPPED). */
    void held() {
        held.incrementAndGet();
    }

    /** Each tick while switched on: when the window has just opened, says so with the count of signals held. */
    void onTick(AutoTradeSettings settings) {
        TradingSession session = settings.tradingSession();
        if (session.mode() == Mode.ALWAYS) {
            wasOpen = null;
            return;
        }
        Instant now = clock.instant();
        Optional<Window> open = windows(session, calendar.sessions()).stream()
                .filter(w -> w.contains(now))
                .findFirst();
        Boolean before = wasOpen;
        wasOpen = open.isPresent();
        if (open.isPresent() && Boolean.FALSE.equals(before)) {
            int count = held.getAndSet(0);
            log.info(
                    "Auto-trading: session window open until {}; {} signal(s) were held while it was closed",
                    open.get().end(),
                    count);
            events.publishEvent(new AutoTradeSessionOpenedEvent(
                    session.describe(), open.get().end(), count));
        }
    }

    Status status(AutoTradeSettings settings) {
        TradingSession session = settings.tradingSession();
        if (session.mode() == Mode.ALWAYS) {
            return new Status(session.mode().name(), session.describe(), true, null, null, false, held.get());
        }
        Instant now = clock.instant();
        Sessions sessions = calendar.sessions();
        List<Window> windows = windows(session, sessions);
        Optional<Window> open = windows.stream().filter(w -> w.contains(now)).findFirst();
        Window shown = open.or(() -> next(windows, now)).orElse(null);
        return new Status(
                session.mode().name(),
                session.describe(),
                open.isPresent(),
                shown == null ? null : shown.start(),
                shown == null ? null : shown.end(),
                sessions.fromIb(),
                held.get());
    }

    /** The spans commands may go out in: each session of the mode, less the buffers. */
    static List<Window> windows(TradingSession session, Sessions sessions) {
        List<Window> raw = new ArrayList<>();
        switch (session.mode()) {
            case EXTENDED -> raw.addAll(sessions.extended().isEmpty() ? sessions.regular() : sessions.extended());
            case CUSTOM -> {
                for (Window regular : sessions.regular()) {
                    LocalDate day =
                            regular.start().atZone(MarketCalendar.NEW_YORK).toLocalDate();
                    raw.add(MarketCalendar.window(day, session.customStart(), session.customEnd()));
                }
            }
            default -> raw.addAll(sessions.regular());
        }
        List<Window> out = new ArrayList<>();
        for (Window w : raw) {
            Instant start = w.start().plusSeconds(60L * session.skipAfterOpenMinutes());
            Instant end = w.end().minusSeconds(60L * session.noEntryBeforeCloseMinutes());
            if (start.isBefore(end)) {
                out.add(new Window(start, end));
            }
        }
        return out;
    }

    private static Optional<Window> next(List<Window> windows, Instant now) {
        return windows.stream().filter(w -> w.start().isAfter(now)).findFirst();
    }

    /** Bars shorter than a day complete during the session; daily and longer ones overnight, sent at the next open. */
    private static boolean intraday(Flip flip) {
        return flip.timeframe().seconds > 0 && flip.timeframe().seconds < 86_400;
    }
}
