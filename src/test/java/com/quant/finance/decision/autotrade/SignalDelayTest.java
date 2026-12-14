package com.quant.finance.decision.autotrade;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class SignalDelayTest {

    private static final Instant BAR = Instant.parse("2026-12-07T14:45:00Z");

    private static AutoTradeCommandEntity sent(String timeframe, Instant at) {
        AutoTradeCommandEntity row = new AutoTradeCommandEntity();
        row.setTimeframe(timeframe);
        row.setBarOpen(BAR);
        row.setCreatedAt(at);
        return row;
    }

    @Test
    void isTheTimeFromTheBarsCloseForIntradayFramesOnly() {
        assertThat(SignalDelay.seconds("M15", BAR, Instant.parse("2026-12-07T15:00:02.500Z")))
                .isEqualTo(2.5);
        assertThat(SignalDelay.seconds("D1", BAR, Instant.parse("2026-12-08T21:00:00Z")))
                .isNull();
        assertThat(SignalDelay.seconds("nonsense", BAR, Instant.now())).isNull();
    }

    @Test
    void theMedianSkipsCommandsWithoutADelay() {
        assertThat(SignalDelay.median(List.of(
                        sent("M15", Instant.parse("2026-12-07T15:00:01Z")),
                        sent("M15", Instant.parse("2026-12-07T15:00:03Z")),
                        sent("D1", Instant.parse("2026-12-08T21:00:00Z")))))
                .isEqualTo(2.0);
        assertThat(SignalDelay.median(List.of())).isNull();
    }
}
