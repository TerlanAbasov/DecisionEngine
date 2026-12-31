package com.quant.finance.decision.autotrade;

import com.quant.finance.decision.autotrade.CommandForwarder.Outcome;
import com.quant.finance.decision.autotrade.SignalScanner.Result;
import com.quant.finance.decision.config.ApplicationProperties;
import com.quant.finance.decision.config.TickTrigger;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import jakarta.annotation.PreDestroy;
import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.stereotype.Component;

/**
 * Every few seconds, while switched on, looks for strategies that changed their mind on a bar that just completed and sends ExecutionEngine a BUY or SELL for each.
 * The tick is cheap: which symbols and timeframes are actually fetched is decided by {@link CheckSchedule}. Ticks never overlap (one thread, fixed delay).
 */
@Component
@Slf4j
public class AutoTradeJob {

    private static final int MIN_TICK_SECONDS = 5;
    private static final Duration START_DELAY = Duration.ofSeconds(15);
    /** Bars of many symbols close together: one tick a moment later covers them all. */
    static final Duration NUDGE_DELAY = Duration.ofSeconds(1);

    private final AutoTradeConfigService config;
    private final SignalScanner scanner;
    private final CommandForwarder forwarder;
    private final Clock clock;
    private final ApplicationProperties properties;
    private final ObservationRegistry observations;
    private final SessionGate gate;
    private final ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
    private volatile boolean running;
    private volatile boolean started;
    private final AtomicBoolean nudged = new AtomicBoolean();
    private volatile RunSummary lastRun;
    /** The latest runs that had something to look at, oldest first (at most {@link #HISTORY}). */
    private final java.util.Deque<RunSummary> history = new java.util.ArrayDeque<>();

    static final int HISTORY = 240;

    AutoTradeJob(
            AutoTradeConfigService config,
            SignalScanner scanner,
            CommandForwarder forwarder,
            Clock clock,
            ApplicationProperties properties,
            ObservationRegistry observations,
            SessionGate gate) {
        this.gate = gate;
        this.config = config;
        this.scanner = scanner;
        this.forwarder = forwarder;
        this.clock = clock;
        this.properties = properties;
        this.observations = observations;
        scheduler.setPoolSize(1);
        scheduler.setThreadNamePrefix("auto-trade-");
        scheduler.setDaemon(true);
        scheduler.initialize();
    }

    @EventListener(ApplicationReadyEvent.class)
    void start() {
        // the interval is read at every wake-up, so app_param autotrade.tickInterval applies without a restart
        TickTrigger ticks = new TickTrigger(this::tick, START_DELAY, () -> Duration.ofSeconds(tickSeconds()), clock);
        scheduler.schedule(ticks, ticks);
        started = true;
        log.info("Auto-trading: checking every {} s while switched on", tickSeconds());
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
                            NUDGE_DELAY.toMillis(),
                            TimeUnit.MILLISECONDS);
        }
    }

    @PreDestroy
    void shutdown() {
        scheduler.shutdown();
    }

    /**
     * One pass in its own trace: the scan, every command and ExecutionEngine's handling of it log under one trace id.
     */
    void tick() {
        Observation.createNotStarted("autotrade.tick", observations).observe(this::runOnce);
    }

    /** One pass; never throws, since a scheduled task that throws is never run again. */
    private void runOnce() {
        try {
            AutoTradeSettings settings = config.current();
            if (!settings.enabled()) {
                return;
            }
            running = true;
            gate.onTick(settings);
            Result scan = scanner.scan(settings, clock.instant());
            Outcome outcome = forwarder.forward(scan.flips());
            if (scan.checked() > 0 || !scan.flips().isEmpty()) {
                lastRun = new RunSummary(
                        clock.instant(),
                        scan.checked(),
                        scan.errors(),
                        scan.flips().size(),
                        outcome.sent(),
                        outcome.rejected(),
                        outcome.failed(),
                        outcome.skipped());
                log.info("Auto-trading: {}", lastRun);
                synchronized (history) {
                    history.addLast(lastRun);
                    while (history.size() > HISTORY) {
                        history.removeFirst();
                    }
                }
            }
        } catch (RuntimeException e) {
            log.error("Auto-trading: tick failed", e);
        } finally {
            running = false;
        }
    }

    public boolean running() {
        return running;
    }

    public RunSummary lastRun() {
        return lastRun;
    }

    /** The latest runs that had something to look at, oldest first; kept in memory, so empty after a restart. */
    public java.util.List<RunSummary> history() {
        synchronized (history) {
            return java.util.List.copyOf(history);
        }
    }

    /** The trading session's state now, for the status. */
    public SessionGate.Status session() {
        return gate.status(config.current());
    }

    public int tickSeconds() {
        return Math.max(MIN_TICK_SECONDS, properties.getAutotrade().getTickSeconds());
    }
}
