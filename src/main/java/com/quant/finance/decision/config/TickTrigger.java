package com.quant.finance.decision.config;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.function.Supplier;
import org.springframework.scheduling.Trigger;
import org.springframework.scheduling.TriggerContext;

/**
 * Runs a job {@code interval} after its last run ended (a fixed delay), the interval read again at every wake-up: it
 * wakes at the latest every second, so a shorter interval set in app_param applies within a second rather than after
 * the longer wait already started. A wake-up before the job is due does nothing. Schedule it with
 * {@code scheduler.schedule(tick, tick)}.
 */
public final class TickTrigger implements Runnable, Trigger {

    static final Duration RECHECK = Duration.ofSeconds(1);

    private final Runnable job;
    private final Supplier<Duration> interval;
    private final Clock clock;
    private final Instant firstDue;
    private volatile Instant lastEnd;

    public TickTrigger(Runnable job, Duration firstDelay, Supplier<Duration> interval, Clock clock) {
        this.job = job;
        this.interval = interval;
        this.clock = clock;
        this.firstDue = clock.instant().plus(firstDelay);
    }

    Instant due() {
        return lastEnd == null ? firstDue : lastEnd.plus(interval.get());
    }

    @Override
    public void run() {
        if (clock.instant().isBefore(due())) {
            return;
        }
        try {
            job.run();
        } finally {
            lastEnd = clock.instant();
        }
    }

    @Override
    public Instant nextExecution(TriggerContext context) {
        Instant now = clock.instant();
        Instant due = due();
        Instant recheck = now.plus(RECHECK);
        if (due.isBefore(now)) {
            return now;
        }
        return due.isBefore(recheck) ? due : recheck;
    }
}
