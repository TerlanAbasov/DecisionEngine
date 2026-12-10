package com.quant.finance.decision.telegram;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class ConfirmationsTest {

    private final MutableClock clock = new MutableClock(Instant.EPOCH);
    private final Confirmations confirmations = new Confirmations(clock);
    private final AtomicInteger runs = new AtomicInteger();

    private String request() {
        return confirmations.request(42, "alice", "Do it", () -> "done " + runs.incrementAndGet());
    }

    @Test
    void confirmRunsTheActionOnce() {
        String token = request();

        assertThat(confirmations.answer(Confirmations.CONFIRM + token, 42).html())
                .isEqualTo("done 1");
        assertThat(confirmations.answer(Confirmations.CONFIRM + token, 42).toast())
                .isEqualTo("Expired");
        assertThat(runs).hasValue(1);
    }

    @Test
    void onlyTheRequesterCanAnswer() {
        String token = request();

        Confirmations.Answer other = confirmations.answer(Confirmations.CONFIRM + token, 7);

        assertThat(other.html()).isNull();
        assertThat(runs).hasValue(0);
        assertThat(confirmations.answer(Confirmations.CONFIRM + token, 42).html())
                .isEqualTo("done 1");
    }

    @Test
    void cancelAndExpiryDoNotRun() {
        String cancelled = request();
        assertThat(confirmations.answer(Confirmations.CANCEL + cancelled, 42).html())
                .startsWith("❌ Cancelled");

        String late = request();
        clock.advance(Confirmations.TTL.plus(Duration.ofSeconds(1)));
        assertThat(confirmations.answer(Confirmations.CONFIRM + late, 42).toast())
                .isEqualTo("Expired");
        assertThat(runs).hasValue(0);
    }

    @Test
    void foreignCallbackDataIsIgnored() {
        assertThat(confirmations.answer("something-else", 42)).isNull();
    }
}
