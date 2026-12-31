package com.quant.finance.decision.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.support.SimpleTriggerContext;

class TickTriggerTest {

    private static final Instant START = Instant.parse("2027-01-01T15:00:00Z");

    private static final class TestClock extends Clock {
        private Instant now = START;

        @Override
        public ZoneId getZone() {
            return ZoneId.of("UTC");
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    private final TestClock clock = new TestClock();
    private final AtomicInteger runs = new AtomicInteger();
    private final AtomicReference<Duration> interval = new AtomicReference<>(Duration.ofSeconds(60));
    private final TickTrigger tick =
            new TickTrigger(runs::incrementAndGet, Duration.ofSeconds(15), interval::get, clock);

    private void at(int seconds) {
        clock.now = START.plusSeconds(seconds);
        tick.run();
    }

    @Test
    void itRunsAfterTheFirstDelayThenTheIntervalAfterEachRun() {
        at(10);
        assertThat(runs).hasValue(0);
        at(15);
        assertThat(runs).hasValue(1);
        at(60);
        assertThat(runs).hasValue(1);
        at(75);
        assertThat(runs).hasValue(2);
    }

    @Test
    void aShorterIntervalAppliesAtOnce() {
        at(15);
        interval.set(Duration.ofSeconds(5));
        at(20);
        assertThat(runs).hasValue(2);
    }

    @Test
    void itWakesAtLeastEverySecond() {
        SimpleTriggerContext context = new SimpleTriggerContext(clock);
        assertThat(tick.nextExecution(context)).isEqualTo(START.plusSeconds(1));
        clock.now = START.plusMillis(14_600);
        assertThat(tick.nextExecution(context)).isEqualTo(START.plusSeconds(15));
    }
}
