package com.quant.finance.decision.engine;

/** Immutable knob-set for one backtest. Build via {@link #builder()}. */
public final class BacktestConfig {
    public final double capital;
    public final double commissionBps; // per side, bps of notional
    public final double slippageBps; // per side
    public final boolean allowShort;
    public final int execLag; // bars between signal and fill (>=1 avoids look-ahead)

    public final double positionSize; // gross exposure multiplier applied to every target position
    public final double riskFreePct; // annual risk-free rate, % — Sharpe/Sortino use excess return
    public final int warmupBars; // leading bars whose P&L is ignored (indicator burn-in)
    public final double stopLossPct; // force-exit an open trade once its loss reaches this % (0 = off)
    public final double takeProfitPct; // force-exit an open trade once its gain reaches this % (0 = off)
    public final StopMode stopMode; // FIXED (default), TRAILING or FIXED_THEN_TRAIL: see RiskExits
    public final double trailingStopPct; // the trail of TRAILING / FIXED_THEN_TRAIL (0 = use stopLossPct)
    public final double trailActivationPct; // FIXED_THEN_TRAIL: gain at which the fixed stop starts trailing
    public final TakeProfitMode takeProfitMode; // FIXED (default), NONE or TRAIL_AFTER_TARGET
    public final double lockInTrailingPct; // TRAIL_AFTER_TARGET: the tight trail once the target is reached
    public final Timeframe timeframe; // resample stored bars up to this frame before running
    public final boolean
            intradayOnly; // hold positions only inside the regular session, never overnight (see MarketSession)
    public final int
            flatBeforeCloseMinutes; // with intradayOnly: every position is closed this many minutes before the close

    private BacktestConfig(Builder builder) {
        this.capital = builder.capital;
        this.commissionBps = builder.commissionBps;
        this.slippageBps = builder.slippageBps;
        this.allowShort = builder.allowShort;
        this.execLag = Math.max(0, builder.execLag);
        this.positionSize = clamp(builder.positionSize, 0.1, 5.0);
        this.riskFreePct = builder.riskFreePct;
        this.warmupBars = Math.max(0, builder.warmupBars);
        this.stopLossPct = Math.max(0, builder.stopLossPct);
        this.takeProfitPct = Math.max(0, builder.takeProfitPct);
        this.stopMode = builder.stopMode == null ? StopMode.FIXED : builder.stopMode;
        this.trailingStopPct = Math.max(0, builder.trailingStopPct);
        this.trailActivationPct = Math.max(0, builder.trailActivationPct);
        this.takeProfitMode = builder.takeProfitMode == null ? TakeProfitMode.FIXED : builder.takeProfitMode;
        this.lockInTrailingPct = Math.max(0, builder.lockInTrailingPct);
        this.timeframe = builder.timeframe == null ? Timeframe.NATIVE : builder.timeframe;
        this.intradayOnly = builder.intradayOnly;
        this.flatBeforeCloseMinutes = Math.max(0, builder.flatBeforeCloseMinutes);
    }

    private static double clamp(double value, double min, double max) {
        return Double.isNaN(value) ? min : Math.max(min, Math.min(max, value));
    }

    public static BacktestConfig defaults() {
        return builder().build();
    }

    public static Builder builder() {
        return new Builder();
    }

    /** A builder holding every setting of this config, so a copy can't silently drop one. */
    public Builder toBuilder() {
        return builder()
                .capital(capital)
                .commissionBps(commissionBps)
                .slippageBps(slippageBps)
                .allowShort(allowShort)
                .execLag(execLag)
                .positionSize(positionSize)
                .riskFreePct(riskFreePct)
                .warmupBars(warmupBars)
                .stopLossPct(stopLossPct)
                .takeProfitPct(takeProfitPct)
                .stopMode(stopMode)
                .trailingStopPct(trailingStopPct)
                .trailActivationPct(trailActivationPct)
                .takeProfitMode(takeProfitMode)
                .lockInTrailingPct(lockInTrailingPct)
                .timeframe(timeframe)
                .intradayOnly(intradayOnly)
                .flatBeforeCloseMinutes(flatBeforeCloseMinutes);
    }

    /** Copy of this config with a different resample timeframe (for per-strategy runs). */
    public BacktestConfig withTimeframe(Timeframe timeframe) {
        return toBuilder()
                .timeframe(timeframe == null ? Timeframe.NATIVE : timeframe)
                .build();
    }

    /** Copy of this config with different stop-loss / take-profit % (for per-strategy runs); the modes are kept. */
    public BacktestConfig withRisk(double stopLossPct, double takeProfitPct) {
        return toBuilder().stopLossPct(stopLossPct).takeProfitPct(takeProfitPct).build();
    }

    /**
     * Why these stop / take-profit settings can't be used, as a sentence; null when they can. The same combinations as
     * ExecutionEngine accepts, so a backtest never models protection live trading refuses.
     */
    public String riskProblem() {
        if (takeProfitMode == TakeProfitMode.TRAIL_AFTER_TARGET) {
            if (stopMode != StopMode.FIXED) {
                return "Trail after target works with a FIXED stop only, as in live trading";
            }
            if (!(takeProfitPct > 0) || !(lockInTrailingPct > 0)) {
                return "Trail after target needs a take profit % and a lock-in trailing % above 0";
            }
            if (lockInTrailingPct >= takeProfitPct) {
                return "Lock-in trailing % must be below the take profit %";
            }
        }
        if (stopMode == StopMode.FIXED_THEN_TRAIL && !(trailActivationPct > 0)) {
            return "A stop that starts trailing later needs an activation % above 0";
        }
        if (stopMode != StopMode.FIXED && !(trailingStopPct > 0) && !(stopLossPct > 0)) {
            return "A trailing stop needs a trailing % (or a stop loss %) above 0";
        }
        if (trailingStopPct > 50 || lockInTrailingPct > 50) {
            return "Trailing percentages must be at most 50";
        }
        return null;
    }

    public static final class Builder {
        private double capital = 100_000;
        private double commissionBps = 1.0;
        private double slippageBps = 2.0;
        private boolean allowShort = true;
        private int execLag = 1;
        private double positionSize = 1.0;
        private double riskFreePct = 0.0;
        private int warmupBars = 0;
        private double stopLossPct = 0.0;
        private double takeProfitPct = 0.0;
        private StopMode stopMode = StopMode.FIXED;
        private double trailingStopPct = 0.0;
        private double trailActivationPct = 0.0;
        private TakeProfitMode takeProfitMode = TakeProfitMode.FIXED;
        private double lockInTrailingPct = 0.0;
        private Timeframe timeframe = Timeframe.NATIVE;
        private boolean intradayOnly = false;
        private int flatBeforeCloseMinutes = 5;

        public Builder capital(double capital) {
            this.capital = capital;
            return this;
        }

        public Builder commissionBps(double commissionBps) {
            this.commissionBps = commissionBps;
            return this;
        }

        public Builder slippageBps(double slippageBps) {
            this.slippageBps = slippageBps;
            return this;
        }

        public Builder allowShort(boolean allowShort) {
            this.allowShort = allowShort;
            return this;
        }

        public Builder execLag(int execLag) {
            this.execLag = execLag;
            return this;
        }

        public Builder positionSize(double positionSize) {
            this.positionSize = positionSize;
            return this;
        }

        public Builder riskFreePct(double riskFreePct) {
            this.riskFreePct = riskFreePct;
            return this;
        }

        public Builder warmupBars(int warmupBars) {
            this.warmupBars = warmupBars;
            return this;
        }

        public Builder stopLossPct(double stopLossPct) {
            this.stopLossPct = stopLossPct;
            return this;
        }

        public Builder takeProfitPct(double takeProfitPct) {
            this.takeProfitPct = takeProfitPct;
            return this;
        }

        public Builder stopMode(StopMode stopMode) {
            this.stopMode = stopMode;
            return this;
        }

        public Builder trailingStopPct(double trailingStopPct) {
            this.trailingStopPct = trailingStopPct;
            return this;
        }

        public Builder trailActivationPct(double trailActivationPct) {
            this.trailActivationPct = trailActivationPct;
            return this;
        }

        public Builder takeProfitMode(TakeProfitMode takeProfitMode) {
            this.takeProfitMode = takeProfitMode;
            return this;
        }

        public Builder lockInTrailingPct(double lockInTrailingPct) {
            this.lockInTrailingPct = lockInTrailingPct;
            return this;
        }

        public Builder timeframe(Timeframe timeframe) {
            this.timeframe = timeframe;
            return this;
        }

        public Builder intradayOnly(boolean intradayOnly) {
            this.intradayOnly = intradayOnly;
            return this;
        }

        public Builder flatBeforeCloseMinutes(int flatBeforeCloseMinutes) {
            this.flatBeforeCloseMinutes = flatBeforeCloseMinutes;
            return this;
        }

        public BacktestConfig build() {
            return new BacktestConfig(this);
        }
    }
}
