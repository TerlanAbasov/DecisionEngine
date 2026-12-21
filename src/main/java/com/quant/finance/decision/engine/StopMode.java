package com.quant.finance.decision.engine;

/** How a backtest's stop behaves; the same modes as ExecutionEngine's strategy.stop_mode. */
public enum StopMode {
    /** A stop at entry - stopLossPct. */
    FIXED,
    /** A trailing stop: trail % below the best price since the entry, moving only in the trade's favour. */
    TRAILING,
    /** A fixed stop until the trade is up trailActivationPct, then a trailing stop. */
    FIXED_THEN_TRAIL;

    public static StopMode from(String value) {
        return value == null || value.isBlank() ? FIXED : valueOf(value.trim().toUpperCase(java.util.Locale.ROOT));
    }
}
