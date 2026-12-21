package com.quant.finance.decision.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Stops and targets on hand-made OHLC bars. Every trade below is entered at the close of bar 0 (100) and held from
 * bar 1, the way a position with execLag 1 is.
 */
class RiskExitsTest {

    private static final double EPS = 1e-9;

    /** Bars from rows of {open, high, low, close}. */
    private static RiskExits.Bars bars(double[]... rows) {
        int length = rows.length;
        double[] open = new double[length];
        double[] high = new double[length];
        double[] low = new double[length];
        double[] close = new double[length];
        for (int i = 0; i < length; i++) {
            open[i] = rows[i][0];
            high[i] = rows[i][1];
            low[i] = rows[i][2];
            close[i] = rows[i][3];
        }
        return new RiskExits.Bars(open, high, low, close);
    }

    private static double[] bar(double open, double high, double low, double close) {
        return new double[] {open, high, low, close};
    }

    /** Flat on bar 0, then {@code side} on every later bar. */
    private static double[] held(int length, double side) {
        double[] position = new double[length];
        for (int i = 1; i < length; i++) {
            position[i] = side;
        }
        return position;
    }

    private static BacktestConfig.Builder config() {
        return BacktestConfig.builder();
    }

    private static RiskExits.Result run(double[] position, RiskExits.Bars prices, BacktestConfig config) {
        return RiskExits.apply(position, prices, prices, -1, config);
    }

    /** The bar with an exit and its fill; fails when there are none or several. */
    private static double[] onlyExit(RiskExits.Result result) {
        double[] found = null;
        for (int i = 0; i < result.exitPrice().length; i++) {
            if (!Double.isNaN(result.exitPrice()[i])) {
                assertNull(found, "a second exit at bar " + i);
                found = new double[] {i, result.exitPrice()[i]};
            }
        }
        assertNotNull(found, "no exit");
        return found;
    }

    private static void assertNoExit(RiskExits.Result result) {
        for (double price : result.exitPrice()) {
            assertTrue(Double.isNaN(price), "unexpected exit at " + price);
        }
    }

    @Test
    void nothingSetChangesNothing() {
        double[] position = held(4, 1);
        RiskExits.Bars prices =
                bars(bar(100, 100, 100, 100), bar(100, 100, 50, 60), bar(60, 61, 59, 60), bar(60, 61, 59, 60));
        RiskExits.Result result = run(position, prices, config().build());
        assertNoExit(result);
        assertEquals(position.length, result.position().length);
        for (int i = 0; i < position.length; i++) {
            assertEquals(position[i], result.position()[i]);
        }
    }

    @Test
    void aFixedStopFillsAtTheStopAndTheTradeIsFlatAfterwards() {
        RiskExits.Bars prices = bars(
                bar(100, 100, 100, 100), bar(100, 100.5, 99.5, 100), bar(100, 100.2, 98.5, 99.2), bar(99, 99, 98, 98));
        RiskExits.Result result =
                run(held(4, 1), prices, config().stopLossPct(1).build());
        double[] exit = onlyExit(result);
        assertEquals(2, exit[0]);
        assertEquals(99, exit[1], EPS, "entry 100 - 1%");
        assertEquals(1, result.position()[2], "held during the bar it was stopped in");
        assertEquals(0, result.position()[3], "flat afterwards, though the strategy still wants the long");
    }

    @Test
    void aGapThroughTheStopFillsAtTheOpenNotAtTheStop() {
        RiskExits.Bars prices = bars(bar(100, 100, 100, 100), bar(97, 98, 96, 97));
        double[] exit = onlyExit(run(held(2, 1), prices, config().stopLossPct(1).build()));
        assertEquals(97, exit[1], EPS, "the stop becomes a market order at the open");
    }

    @Test
    void aFixedTargetFillsAtTheTarget() {
        RiskExits.Bars prices = bars(bar(100, 100, 100, 100), bar(100, 103, 99.5, 102), bar(102, 106, 101, 105));
        double[] exit = onlyExit(
                run(held(3, 1), prices, config().stopLossPct(1).takeProfitPct(5).build()));
        assertEquals(2, exit[0]);
        assertEquals(105, exit[1], EPS);
    }

    @Test
    void aBarReachingBothTheStopAndTheTargetIsCountedAsTheStop() {
        RiskExits.Bars prices = bars(bar(100, 100, 100, 100), bar(100, 106, 98, 104));
        double[] exit = onlyExit(
                run(held(2, 1), prices, config().stopLossPct(1).takeProfitPct(5).build()));
        assertEquals(99, exit[1], EPS, "the order inside a bar is unknown, so the worse fill is assumed");
    }

    @Test
    void noTakeProfitModeIgnoresTheTarget() {
        RiskExits.Bars prices = bars(bar(100, 100, 100, 100), bar(100, 120, 99.5, 118));
        BacktestConfig config = config().stopLossPct(1)
                .takeProfitPct(5)
                .takeProfitMode(TakeProfitMode.NONE)
                .build();
        assertNoExit(run(held(2, 1), prices, config));
    }

    @Test
    void aTrailingStopFollowsTheBestHighOnlyAfterTheBar() {
        BacktestConfig config =
                config().stopMode(StopMode.TRAILING).trailingStopPct(2).build();
        // bar 1 runs to 110 and back to 108: the stop is still 98 inside that bar, so no exit
        // after it the stop is 110 * 0.98 = 107.8; bar 2 trades down to 107
        RiskExits.Bars prices = bars(
                bar(100, 100, 100, 100), bar(100, 110, 99, 108), bar(108, 108.5, 107, 107.5), bar(107, 107, 107, 107));
        RiskExits.Result result = run(held(4, 1), prices, config);
        double[] exit = onlyExit(result);
        assertEquals(2, exit[0]);
        assertEquals(107.8, exit[1], EPS);
    }

    @Test
    void aTrailingStopStartsAtTheEntryMinusTheTrail() {
        BacktestConfig config =
                config().stopMode(StopMode.TRAILING).trailingStopPct(2).build();
        RiskExits.Bars prices = bars(bar(100, 100, 100, 100), bar(100, 100, 97.5, 98));
        double[] exit = onlyExit(run(held(2, 1), prices, config));
        assertEquals(98, exit[1], EPS);
    }

    @Test
    void aTrailingStopWithoutItsOwnTrailUsesTheStopLoss() {
        BacktestConfig config =
                config().stopMode(StopMode.TRAILING).stopLossPct(3).build();
        RiskExits.Bars prices = bars(bar(100, 100, 100, 100), bar(100, 100, 96.5, 97));
        double[] exit = onlyExit(run(held(2, 1), prices, config));
        assertEquals(97, exit[1], EPS);
    }

    @Test
    void aTrailingStopNeverMovesBack() {
        BacktestConfig config =
                config().stopMode(StopMode.TRAILING).trailingStopPct(5).build();
        // best 110 -> stop 104.5; the price falls to 105 and recovers without touching it, then breaks 104.5
        RiskExits.Bars prices = bars(
                bar(100, 100, 100, 100),
                bar(100, 110, 100, 109),
                bar(109, 109, 105, 106),
                bar(106, 107, 105, 106),
                bar(106, 106, 104, 104.2));
        double[] exit = onlyExit(run(held(5, 1), prices, config));
        assertEquals(4, exit[0]);
        assertEquals(104.5, exit[1], EPS);
    }

    @Test
    void fixedThenTrailKeepsTheFixedStopUntilTheActivation() {
        BacktestConfig config = config().stopMode(StopMode.FIXED_THEN_TRAIL)
                .stopLossPct(1)
                .trailActivationPct(5)
                .trailingStopPct(1)
                .build();
        // bar 1 reaches 104 (below the 105 activation): the stop stays at 99, so 101 is no exit
        // bar 2 reaches 106: the stop becomes max(105 * 0.99, 106 * 0.99) = 104.94; bar 3 trades at 104.5
        RiskExits.Bars prices = bars(
                bar(100, 100, 100, 100),
                bar(100, 104, 101, 103),
                bar(103, 106, 103, 105.5),
                bar(105.5, 105.5, 104.5, 105));
        RiskExits.Result result = run(held(4, 1), prices, config);
        double[] exit = onlyExit(result);
        assertEquals(3, exit[0]);
        assertEquals(106 * 0.99, exit[1], EPS);
    }

    @Test
    void fixedThenTrailNeverPutsTheStopBelowTheFixedOne() {
        BacktestConfig config = config().stopMode(StopMode.FIXED_THEN_TRAIL)
                .stopLossPct(1)
                .trailActivationPct(0.5)
                .trailingStopPct(10)
                .build();
        // activation at 100.5 with a 10% trail would put the stop at 90.45: the fixed 99 stays
        RiskExits.Bars prices = bars(bar(100, 100, 100, 100), bar(100, 101, 100, 100.5), bar(100.5, 100.5, 98.9, 99));
        double[] exit = onlyExit(run(held(3, 1), prices, config));
        assertEquals(99, exit[1], EPS);
    }

    @Test
    void trailAfterTargetLocksInInsteadOfTakingTheProfit() {
        BacktestConfig config = config().stopLossPct(1)
                .takeProfitPct(5)
                .takeProfitMode(TakeProfitMode.TRAIL_AFTER_TARGET)
                .lockInTrailingPct(1)
                .build();
        // bar 1 runs to 108: no exit at 105; the stop becomes max(105 * 0.99, 108 * 0.99) = 106.92
        RiskExits.Bars prices = bars(
                bar(100, 100, 100, 100),
                bar(100, 108, 100, 107.5),
                bar(107.5, 109, 107, 108.5),
                bar(108.5, 108.6, 107.5, 107.6));
        RiskExits.Result result = run(held(4, 1), prices, config);
        double[] exit = onlyExit(result);
        assertEquals(3, exit[0], "bar 2 lifted the stop to 109 * 0.99 = 107.91 and bar 3 broke it");
        assertEquals(109 * 0.99, exit[1], EPS);
    }

    @Test
    void aShortSaleMirrorsTheStopAndTheTarget() {
        RiskExits.Bars prices = bars(bar(100, 100, 100, 100), bar(100, 101.5, 99.5, 101));
        double[] exit = onlyExit(run(
                held(2, -1), prices, config().stopLossPct(1).takeProfitPct(5).build()));
        assertEquals(101, exit[1], EPS, "a short's stop is above the entry");

        RiskExits.Bars falling = bars(bar(100, 100, 100, 100), bar(100, 100.5, 94, 95));
        double[] target = onlyExit(run(
                held(2, -1), falling, config().stopLossPct(1).takeProfitPct(5).build()));
        assertEquals(95, target[1], EPS, "a short's target is below the entry");
    }

    @Test
    void aShortTrailingStopFollowsTheLowestLow() {
        BacktestConfig config =
                config().stopMode(StopMode.TRAILING).trailingStopPct(2).build();
        RiskExits.Bars prices =
                bars(bar(100, 100, 100, 100), bar(100, 101, 90, 91), bar(91, 92, 91, 92), bar(92, 92, 92, 92));
        double[] exit = onlyExit(run(held(4, -1), prices, config));
        assertEquals(2, exit[0]);
        assertEquals(90 * 1.02, exit[1], EPS);
    }

    @Test
    void anInverseInstrumentIsProtectedLikeALong() {
        RiskExits.Bars longLeg = bars(bar(50, 50, 50, 50), bar(50, 50, 50, 50));
        RiskExits.Bars inverse = bars(bar(20, 20, 20, 20), bar(20, 20.1, 19.7, 19.8));
        RiskExits.Result result = RiskExits.apply(
                held(2, -1), longLeg, inverse, 1, config().stopLossPct(1).build());
        double[] exit = onlyExit(result);
        assertEquals(19.8, exit[1], EPS, "bought at 20, stopped 1% below");
    }

    @Test
    void afterAStopANewSignalInTheOtherDirectionTradesAgain() {
        double[] position = {0, 1, 1, -1, -1};
        RiskExits.Bars prices = bars(
                bar(100, 100, 100, 100),
                bar(100, 100, 98, 98.5),
                bar(98.5, 99, 98, 98.5),
                bar(98.5, 99, 98, 98.6),
                bar(98.6, 98.7, 98.3, 98.4));
        RiskExits.Result result = run(position, prices, config().stopLossPct(1).build());
        assertEquals(0, result.position()[2], "still long-wanted after the stop: flat");
        assertEquals(-1, result.position()[3], "a flip re-arms the entry");
        assertEquals(-1, result.position()[4]);
    }

    @Test
    void theRiskRulesMatchWhatLiveTradingAccepts() {
        assertNull(config().stopLossPct(1).takeProfitPct(10).build().riskProblem());
        assertNotNull(config().stopMode(StopMode.TRAILING)
                .takeProfitPct(10)
                .takeProfitMode(TakeProfitMode.TRAIL_AFTER_TARGET)
                .lockInTrailingPct(1)
                .trailingStopPct(2)
                .build()
                .riskProblem());
        assertNotNull(config().stopLossPct(1)
                .takeProfitPct(5)
                .takeProfitMode(TakeProfitMode.TRAIL_AFTER_TARGET)
                .lockInTrailingPct(5)
                .build()
                .riskProblem());
        assertNotNull(config().stopMode(StopMode.FIXED_THEN_TRAIL)
                .stopLossPct(1)
                .trailingStopPct(1)
                .build()
                .riskProblem());
        assertNotNull(config().stopMode(StopMode.TRAILING).build().riskProblem());
        assertNotNull(
                config().stopMode(StopMode.TRAILING).trailingStopPct(60).build().riskProblem());
    }

    @Test
    void aCopiedConfigKeepsItsModes() {
        BacktestConfig config = config().stopMode(StopMode.FIXED_THEN_TRAIL)
                .stopLossPct(1)
                .trailingStopPct(2)
                .trailActivationPct(3)
                .takeProfitMode(TakeProfitMode.NONE)
                .lockInTrailingPct(0.5)
                .build();
        for (BacktestConfig copy : new BacktestConfig[] {config.withRisk(2, 8), config.withTimeframe(Timeframe.D1)}) {
            assertEquals(StopMode.FIXED_THEN_TRAIL, copy.stopMode);
            assertEquals(2, copy.trailingStopPct);
            assertEquals(3, copy.trailActivationPct);
            assertEquals(TakeProfitMode.NONE, copy.takeProfitMode);
            assertEquals(0.5, copy.lockInTrailingPct);
        }
    }
}
