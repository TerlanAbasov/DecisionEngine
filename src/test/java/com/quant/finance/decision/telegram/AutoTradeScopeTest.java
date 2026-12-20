package com.quant.finance.decision.telegram;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.quant.finance.decision.autotrade.AutoTradeSettings;
import com.quant.finance.decision.autotrade.AutoTradeSettings.OrderType;
import com.quant.finance.decision.autotrade.AutoTradeSettings.TimeInForce;
import com.quant.finance.decision.autotrade.StrategyPlan;
import com.quant.finance.decision.autotrade.StrategyPlan.Assignment;
import java.util.List;
import org.junit.jupiter.api.Test;

/** /status names the strategy plan while it is in use, and the settings' lists otherwise. */
class AutoTradeScopeTest {

    private static final AutoTradeSettings SETTINGS =
            new AutoTradeSettings(true, null, 1, OrderType.MKT, TimeInForce.DAY, List.of(), List.of("AAPL"), 25);

    @Test
    void thePlanIsNamedWhileItIsInUse() {
        StrategyPlan plan = new StrategyPlan(List.of(
                new Assignment("kalman_trend", List.of("AAOI", "MULL"), true),
                new Assignment("kama_trend", List.of("AAOI"), true)));
        assertEquals(", plan: 2 strategies on 2 tickers (3 pairs)", AutoTradeCommands.scopeOf(SETTINGS, plan));
    }

    @Test
    void theSettingsListsAreNamedWithoutAPlan() {
        assertEquals(", strategies: all enabled, symbols: 1", AutoTradeCommands.scopeOf(SETTINGS, StrategyPlan.EMPTY));
    }
}
