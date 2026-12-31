package com.quant.finance.decision.autotrade;

import com.quant.finance.decision.config.ApplicationProperties;
import com.quant.finance.decision.config.ExecutorConfig;
import com.quant.finance.decision.config.TickTrigger;
import com.quant.finance.decision.event.Events.SignalFlipEvent;
import com.quant.finance.decision.service.StrategyService;
import com.quant.finance.decision.service.UniverseService;
import com.quant.finance.decision.telegram.SignalWatchEntity;
import com.quant.finance.decision.telegram.SignalWatchRepository;
import jakarta.annotation.PreDestroy;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.stereotype.Component;

/**
 * Sends a {@link SignalFlipEvent} when a watched strategy changes its mind on a bar that just completed, whether or not auto-trading is on. Uses its
 * own {@link SignalScanner} (so its own fetch schedule, independent of the auto-trading job) and runs only while the Telegram bot is on and something is
 * watched. Each (strategy, symbol, timeframe, bar) is reported once.
 */
@Slf4j
@Component
public class SignalWatchJob {

    private static final Duration START_DELAY = Duration.ofSeconds(20);
    private static final Duration REMEMBER = Duration.ofDays(3);

    private final SignalScanner scanner;
    private final SignalWatchRepository watches;
    private final ApplicationEventPublisher events;
    private final ApplicationProperties properties;
    private final Clock clock;
    private final Map<String, Instant> reported = new ConcurrentHashMap<>();
    private final ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
    private volatile Instant since;
    private volatile boolean started;
    private final AtomicBoolean nudged = new AtomicBoolean();

    @Autowired
    SignalWatchJob(
            StrategyService strategies,
            UniverseService universe,
            LiveDataSource data,
            @Qualifier(ExecutorConfig.BACKTEST_EXECUTOR) Executor executor,
            SignalWatchRepository watches,
            ApplicationEventPublisher events,
            ApplicationProperties properties,
            Clock clock) {
        this(new SignalScanner(strategies, universe, data, executor, null), watches, events, properties, clock);
    }

    SignalWatchJob(
            SignalScanner scanner,
            SignalWatchRepository watches,
            ApplicationEventPublisher events,
            ApplicationProperties properties,
            Clock clock) {
        this.scanner = scanner;
        this.watches = watches;
        this.events = events;
        this.properties = properties;
        this.clock = clock;
        scheduler.setPoolSize(1);
        scheduler.setThreadNamePrefix("signal-watch-");
        scheduler.setDaemon(true);
    }

    @EventListener(ApplicationReadyEvent.class)
    void start() {
        if (!properties.getTelegram().isEnabled()) {
            return;
        }
        since = clock.instant();
        scheduler.initialize();
        // the interval is read at every wake-up, so app_param autotrade.tickInterval applies without a restart
        TickTrigger ticks = new TickTrigger(
                this::tick,
                START_DELAY,
                () -> Duration.ofSeconds(Math.max(5, properties.getAutotrade().getTickSeconds())),
                clock);
        scheduler.schedule(ticks, ticks);
        started = true;
        log.info(
                "Signal watch: checking watched strategies every {} s",
                Math.max(5, properties.getAutotrade().getTickSeconds()));
    }

    /** A live bar arrived: check soon rather than at the next tick (the schedule decides what is actually due). */
    @EventListener
    void onBarsArrived(LiveBarsArrived event) {
        if (started && nudged.compareAndSet(false, true)) {
            scheduler
                    .getScheduledExecutor()
                    .schedule(
                            () -> {
                                nudged.set(false);
                                tick();
                            },
                            AutoTradeJob.NUDGE_DELAY.toMillis(),
                            TimeUnit.MILLISECONDS);
        }
    }

    @PreDestroy
    void shutdown() {
        scheduler.shutdown();
    }

    /** One pass; never throws (a scheduled task that throws is not run again). */
    void tick() {
        try {
            runOnce(clock.instant());
        } catch (RuntimeException e) {
            log.error("Signal watch: tick failed", e);
        }
    }

    /** Scans what is watched and publishes the new flips; returns how many it published. */
    int runOnce(Instant now) {
        List<SignalWatchEntity> watched = watches.findAllByOrderByStrategyAscSymbolAsc();
        if (watched.isEmpty()) {
            return 0;
        }
        if (since == null) {
            since = now;
        }
        Set<String> strategies = new LinkedHashSet<>();
        Set<String> symbols = new LinkedHashSet<>();
        boolean wholeUniverse = false;
        for (SignalWatchEntity watch : watched) {
            strategies.add(watch.getStrategy());
            if (watch.getSymbol() == null) {
                wholeUniverse = true;
            } else {
                symbols.add(watch.getSymbol());
            }
        }
        AutoTradeSettings settings = new AutoTradeSettings(
                true,
                since,
                1,
                AutoTradeSettings.OrderType.MKT,
                AutoTradeSettings.TimeInForce.DAY,
                List.copyOf(strategies),
                wholeUniverse ? List.of() : List.copyOf(symbols),
                1);
        SignalScanner.Result scan = scanner.scan(settings, now);
        reported.values().removeIf(at -> at.isBefore(now.minus(REMEMBER)));
        int published = 0;
        for (Flip flip : scan.flips()) {
            if (!isWatched(watched, flip)) {
                continue;
            }
            String key = flip.strategy() + "|" + flip.symbol() + "|" + flip.timeframe() + "|" + flip.barOpen();
            if (reported.putIfAbsent(key, now) != null) {
                continue;
            }
            events.publishEvent(new SignalFlipEvent(
                    flip.strategy(),
                    flip.symbol(),
                    flip.timeframe().name(),
                    flip.side().name(),
                    flip.close(),
                    flip.barOpen()));
            published++;
        }
        if (published > 0) {
            log.info("Signal watch: {} new watched signal(s)", published);
        }
        return published;
    }

    private static boolean isWatched(List<SignalWatchEntity> watched, Flip flip) {
        for (SignalWatchEntity watch : watched) {
            if (watch.getStrategy().equals(flip.strategy())
                    && (watch.getSymbol() == null || watch.getSymbol().equals(flip.symbol()))) {
                return true;
            }
        }
        return false;
    }
}
