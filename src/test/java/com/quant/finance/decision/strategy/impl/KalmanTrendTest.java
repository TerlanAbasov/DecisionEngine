package com.quant.finance.decision.strategy.impl;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import com.quant.finance.decision.strategy.BarSeries;
import com.quant.finance.decision.strategy.Indicators;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Kalman Trend gives exactly what strategy-matrix's kalman_detect gives (expected values computed by its Python code). */
class KalmanTrendTest {

    private static final double[] CLOSES = {100, 101, 102, 101.5, 103, 104, 103, 101, 99, 98, 99.5, 100, 102, 104, 105};

    /** orb930.indicators.kalman_filter(CLOSES), q 0.01, r 1.0. */
    private static final double[] EXPECTED_LINE = {
        100.0,
        100.3388375382,
        100.7684488201,
        100.9233492472,
        101.3002548691,
        101.7341567672,
        101.918747703,
        101.794885137,
        101.4413384696,
        101.0280204996,
        100.8521062787,
        100.7573432747,
        100.8916827526,
        101.2200172517,
        101.6117982354
    };

    /** The positions kalman_detect holds on those closes. */
    private static final double[] EXPECTED_SIGNAL = {0, 0, 1, 1, 1, 1, 1, -1, -1, -1, -1, -1, 1, 1, 1};

    private final KalmanTrend strategy = new KalmanTrend();

    private static BarSeries series(double[] closes) {
        int length = closes.length;
        Instant[] dates = new Instant[length];
        double[] volume = new double[length];
        for (int i = 0; i < length; i++) {
            dates[i] = Instant.parse("2026-01-01T00:00:00Z").plusSeconds(i * 86_400L);
            volume[i] = 1000;
        }
        return new BarSeries("TEST", dates, closes.clone(), closes.clone(), closes.clone(), closes.clone(), volume);
    }

    @Test
    void defaultsAreStrategyMatrixs() {
        assertEquals(Map.of("q", 0.01, "r", 1.0), strategy.defaultParams());
    }

    @Test
    void filterMatchesStrategyMatrix() {
        assertArrayEquals(EXPECTED_LINE, Indicators.kalman(CLOSES, 0.01, 1.0), 1e-9);
    }

    @Test
    void signalsMatchStrategyMatrixAndStartOnTheThirdBar() {
        assertArrayEquals(EXPECTED_SIGNAL, strategy.generateSignals(series(CLOSES), Map.of()), 0);
    }

    @Test
    void aMissingCloseKeepsTheEstimate() {
        double[] line = Indicators.kalman(new double[] {100, Double.NaN, 101}, 0.01, 1.0);
        assertEquals(line[0], line[1], 0);
    }
}
