package com.quant.finance.decision.autotrade;

import static org.junit.jupiter.api.Assertions.*;

import com.quant.finance.decision.autotrade.StrategyPlan.Assignment;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** The strategy plan: what counts as active, how it is read by symbol and by strategy, and what is refused. */
class StrategyPlanTest {

    private static final Set<String> KNOWN = Set.of("kalman_trend", "kama_trend", "ema_cross");

    private static StrategyPlan plan(Assignment... rows) {
        return new StrategyPlan(List.of(rows));
    }

    @Test
    void onlyRowsThatAreOnAndHaveTickersAreActive() {
        StrategyPlan plan = plan(
                new Assignment("kalman_trend", List.of("AAOI", "MULL"), true),
                new Assignment("kama_trend", List.of("TQQQ"), false),
                new Assignment("ema_cross", List.of(), true));
        assertTrue(plan.inUse());
        assertEquals(1, plan.active().size());
        assertEquals(2, plan.pairs());
        assertFalse(StrategyPlan.EMPTY.inUse());
        assertFalse(plan(new Assignment("kama_trend", List.of("TQQQ"), false)).inUse());
    }

    @Test
    void aTickerSharedByTwoStrategiesListsBoth() {
        StrategyPlan plan = plan(
                new Assignment("kalman_trend", List.of("AAOI", "NVDA"), true),
                new Assignment("ema_cross", List.of("NVDA"), true));
        assertEquals(
                Map.of("AAOI", List.of("kalman_trend"), "NVDA", List.of("kalman_trend", "ema_cross")),
                plan.strategiesBySymbol());
        assertEquals(
                Map.of("kalman_trend", List.of("AAOI", "NVDA"), "ema_cross", List.of("NVDA")),
                plan.symbolsByStrategy());
        assertEquals(2, plan.symbolCount());
        assertEquals(3, plan.pairs());
    }

    @Test
    void validationTrimsUpperCasesAndDropsRepeatedTickers() {
        StrategyPlan plan = plan(new Assignment(" kalman_trend ", List.of(" aaoi", "AAOI", "", "mull"), true))
                .validated(KNOWN::contains);
        assertEquals(List.of(new Assignment("kalman_trend", List.of("AAOI", "MULL"), true)), plan.assignments());
    }

    @Test
    void unknownStrategiesRepeatsBadTickersAndEmptyRowsAreRefused() {
        assertThrows(IllegalArgumentException.class, () -> plan(new Assignment("nope", List.of("AAPL"), true))
                .validated(KNOWN::contains));
        assertThrows(IllegalArgumentException.class, () -> plan(
                        new Assignment("kama_trend", List.of("AAPL"), true),
                        new Assignment("kama_trend", List.of("MSFT"), true))
                .validated(KNOWN::contains));
        assertThrows(
                IllegalArgumentException.class, () -> plan(new Assignment("kama_trend", List.of("NOT A TICKER"), true))
                        .validated(KNOWN::contains));
        assertThrows(IllegalArgumentException.class, () -> plan(new Assignment("kama_trend", List.of(" "), true))
                .validated(KNOWN::contains));
        assertThrows(IllegalArgumentException.class, () -> plan(new Assignment(null, List.of("AAPL"), true))
                .validated(KNOWN::contains));
    }

    @Test
    void aMissingListIsAnEmptyPlan() {
        assertEquals(List.of(), new StrategyPlan(null).assignments());
    }
}
