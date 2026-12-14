package com.quant.finance.decision.autotrade;

import com.quant.finance.decision.data.MarketDataChannel;
import com.quant.finance.decision.data.MarketDataSettingsService;
import jakarta.annotation.PreDestroy;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Every {@link #EVERY} looks at live trading as a whole and raises a {@link LiveIncident} when something changes
 * for the worse (and, for the stream, when it recovers): each condition fires once when it starts, not on every
 * check. Watched: ExecutionEngine's stream down for {@link #DOWN_AFTER} while auto-trading reads IBKR data; 1-minute
 * windows falling behind in regular hours; the median delay from bar close to command over {@link #SLOW_AFTER}; and
 * {@link #FAILING_COUNT} or more refused or unanswered commands within {@link #FAILING_WITHIN}.
 */
@Slf4j
@Component
public class LiveMonitor {

    static final Duration EVERY = Duration.ofSeconds(30);
    static final Duration DOWN_AFTER = Duration.ofMinutes(2);
    static final Duration SLOW_AFTER = Duration.ofSeconds(10);
    static final Duration DELAY_WINDOW = Duration.ofMinutes(30);
    static final int DELAY_MIN_SAMPLES = 3;
    static final int FAILING_COUNT = 3;
    static final Duration FAILING_WITHIN = Duration.ofMinutes(10);
    private static final Duration PURGE_EVERY = Duration.ofHours(6);

    private final IbkrLiveFeed feed;
    private final AutoTradeConfigService config;
    private final AutoTradeCommandRepository commands;
    private final MarketDataSettingsService marketData;
    private final LiveEventLog eventLog;
    private final ApplicationEventPublisher events;
    private final Clock clock;
    private ScheduledExecutorService timer;

    private Instant notStreamingSince;
    private boolean downRaised;
    private Set<String> behind = Set.of();
    private boolean slowRaised;
    private boolean failingRaised;
    private Instant lastPurge;

    public LiveMonitor(
            IbkrLiveFeed feed,
            AutoTradeConfigService config,
            AutoTradeCommandRepository commands,
            MarketDataSettingsService marketData,
            LiveEventLog eventLog,
            ApplicationEventPublisher events,
            Clock clock) {
        this.feed = feed;
        this.config = config;
        this.commands = commands;
        this.marketData = marketData;
        this.eventLog = eventLog;
        this.events = events;
        this.clock = clock;
    }

    @EventListener(ApplicationReadyEvent.class)
    void start() {
        timer = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "live-monitor");
            thread.setDaemon(true);
            return thread;
        });
        timer.scheduleWithFixedDelay(this::safeCheck, EVERY.toSeconds(), EVERY.toSeconds(), TimeUnit.SECONDS);
    }

    @PreDestroy
    void stop() {
        if (timer != null) {
            timer.shutdownNow();
        }
    }

    private void safeCheck() {
        try {
            check();
        } catch (RuntimeException e) {
            log.warn("Live monitor: check failed: {}", e.toString());
        }
    }

    synchronized void check() {
        Instant now = clock.instant();
        boolean trading = config.current().enabled();
        boolean ibkr = marketData.current().liveChannel() == MarketDataChannel.IBKR;
        IbkrLiveFeed.FeedStatus status = feed.status();
        checkStream(status, trading && ibkr, now);
        checkBehind(status, ibkr, now);
        checkCommands(now);
        if (lastPurge == null || !now.isBefore(lastPurge.plus(PURGE_EVERY))) {
            lastPurge = now;
            eventLog.purge();
        }
    }

    private void checkStream(IbkrLiveFeed.FeedStatus status, boolean matters, Instant now) {
        boolean wanted = matters && status.configured() && !status.windows().isEmpty();
        if (!wanted || status.streaming()) {
            if (downRaised && status.streaming()) {
                raise(LiveIncident.Kind.STREAM_UP, null, "ExecutionEngine's live stream is delivering again", now);
            }
            downRaised = false;
            notStreamingSince = null;
            return;
        }
        if (notStreamingSince == null) {
            notStreamingSince = status.downSince() != null ? status.downSince() : now;
        }
        if (!downRaised && !now.isBefore(notStreamingSince.plus(DOWN_AFTER))) {
            downRaised = true;
            raise(
                    LiveIncident.Kind.STREAM_DOWN,
                    null,
                    "ExecutionEngine's live stream has been down since " + notStreamingSince
                            + "; each check reads /bars instead (slower, still trading)",
                    now);
        }
    }

    private void checkBehind(IbkrLiveFeed.FeedStatus status, boolean ibkr, Instant now) {
        Set<String> current = new TreeSet<>();
        if (ibkr && status.streaming()) {
            status.windows().stream().filter(IbkrLiveFeed.WindowStatus::behind).forEach(w -> current.add(w.symbol()));
        }
        Set<String> fresh = new TreeSet<>(current);
        fresh.removeAll(behind);
        behind = Set.copyOf(current);
        if (!fresh.isEmpty()) {
            raise(
                    LiveIncident.Kind.BEHIND,
                    fresh.size() == 1 ? fresh.iterator().next() : null,
                    "No new 1-minute bar for over 2 min although the stream is up: " + String.join(", ", fresh)
                            + " (read from /bars until bars arrive again)",
                    now);
        }
    }

    private void checkCommands(Instant now) {
        List<AutoTradeCommandEntity> recent = commands.findByCreatedAtGreaterThanEqual(now.minus(DELAY_WINDOW));
        List<AutoTradeCommandEntity> sent = recent.stream()
                .filter(c -> CommandStatus.SENT.name().equals(c.getStatus()))
                .toList();
        Double median = SignalDelay.median(sent);
        long samples = sent.stream().filter(c -> SignalDelay.seconds(c) != null).count();
        boolean slow = median != null && samples >= DELAY_MIN_SAMPLES && median > SLOW_AFTER.toSeconds();
        if (slow && !slowRaised) {
            raise(
                    LiveIncident.Kind.SLOW_SIGNALS,
                    null,
                    String.format(
                            Locale.ROOT,
                            "Median delay from bar close to command is %.1f s over the last %d min (%d commands)",
                            median,
                            DELAY_WINDOW.toMinutes(),
                            samples),
                    now);
        }
        slowRaised = slow;

        Instant since = now.minus(FAILING_WITHIN);
        List<AutoTradeCommandEntity> failing = recent.stream()
                .filter(c -> c.getCreatedAt() != null && !c.getCreatedAt().isBefore(since))
                .filter(c -> CommandStatus.REJECTED.name().equals(c.getStatus())
                        || CommandStatus.FAILED.name().equals(c.getStatus()))
                .toList();
        boolean isFailing = failing.size() >= FAILING_COUNT;
        if (isFailing && !failingRaised) {
            AutoTradeCommandEntity last = failing.stream()
                    .max(java.util.Comparator.comparing(AutoTradeCommandEntity::getCreatedAt))
                    .orElseThrow();
            raise(
                    LiveIncident.Kind.COMMANDS_FAILING,
                    null,
                    failing.size() + " commands refused or unanswered in the last " + FAILING_WITHIN.toMinutes()
                            + " min; latest: " + last.getSymbol() + " " + last.getStatus() + " "
                            + (last.getResponse() == null ? "" : last.getResponse()),
                    now);
        }
        failingRaised = isFailing;
    }

    private void raise(LiveIncident.Kind kind, String symbol, String detail, Instant now) {
        log.warn("Live monitor: {} {}", kind, detail);
        events.publishEvent(new LiveIncident(kind, symbol, detail, now));
    }
}
