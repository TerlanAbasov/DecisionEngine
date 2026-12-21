package com.quant.finance.decision.engine;

/** How a backtest takes profit; the same modes as ExecutionEngine's strategy.take_profit_mode. */
public enum TakeProfitMode {
    /** Exit at entry + takeProfitPct. */
    FIXED,
    /** No take profit: the stop or the strategy exits. */
    NONE,
    /** At entry + takeProfitPct the (fixed) stop becomes a trail of lockInTrailingPct. FIXED stop only. */
    TRAIL_AFTER_TARGET;

    public static TakeProfitMode from(String value) {
        return value == null || value.isBlank() ? FIXED : valueOf(value.trim().toUpperCase(java.util.Locale.ROOT));
    }
}
