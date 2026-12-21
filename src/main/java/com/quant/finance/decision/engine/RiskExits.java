package com.quant.finance.decision.engine;

import java.util.Arrays;

/**
 * Stop loss and take profit as resting orders on OHLC bars, the way ExecutionEngine's native IB orders behave live.
 *
 * <p>A position held during bar {@code i} was filled at the close of bar {@code i-1}; that close is the trade's entry.
 * During every held bar, starting with the first:
 * <ul>
 *   <li>if the bar opens beyond the stop it exits at the open (a gap), else if its low (a short's high) reaches the stop
 *       it exits at the stop;</li>
 *   <li>otherwise the same for the target, at the open or at the target;</li>
 *   <li>a bar that reaches both exits at the stop: the order of prices inside a bar is unknown, so the worse case is
 *       assumed;</li>
 *   <li>a stop that trails moves only after a bar is complete, from the best high (a short's low) so far, and never
 *       back.</li>
 * </ul>
 * The exit bar counts its return up to the fill ({@link Result#exitPrice}); from the next bar the position is flat and
 * stays flat until the strategy stops asking for that direction, as before.
 *
 * <p>Modes ({@link BacktestConfig}): stop FIXED (entry - SL%), TRAILING (trail% from the best price, starting at entry -
 * trail%), FIXED_THEN_TRAIL (fixed until the best price reaches entry + activation%, then trailing, never worse than
 * the fixed stop); take profit FIXED (entry + TP%), NONE, TRAIL_AFTER_TARGET (at entry + TP% the stop becomes a trail
 * of lock-in%). A short mirrors all of it.
 */
final class RiskExits {

    private RiskExits() {}

    /** The prices of the instrument one direction trades. */
    record Bars(double[] open, double[] high, double[] low, double[] close) {}

    /**
     * {@code position}: the positions after the exits. {@code exitPrice[i]}: the fill of an exit inside bar {@code i},
     * NaN where there is none.
     */
    record Result(double[] position, double[] exitPrice) {}

    /** Whether any stop or take profit is set at all. */
    static boolean active(BacktestConfig config) {
        boolean stop =
                switch (config.stopMode) {
                    case FIXED -> config.stopLossPct > 0;
                    case TRAILING, FIXED_THEN_TRAIL -> trail(config) > 0 || config.stopLossPct > 0;
                };
        boolean takeProfit = config.takeProfitMode != TakeProfitMode.NONE && config.takeProfitPct > 0;
        return stop || takeProfit;
    }

    /**
     * @param requested  the positions the strategy asks for, bar by bar
     * @param longBars   prices of what a positive position holds
     * @param shortBars  prices of what a negative position holds
     * @param shortSign  -1: a negative position is a short sale of {@code shortBars}; +1: it is a long position in
     *                   {@code shortBars} (an inverse instrument)
     */
    static Result apply(double[] requested, Bars longBars, Bars shortBars, int shortSign, BacktestConfig config) {
        int length = requested.length;
        double[] out = requested.clone();
        double[] exitPrice = new double[length];
        Arrays.fill(exitPrice, Double.NaN);
        if (!active(config)) {
            return new Result(out, exitPrice);
        }
        int currentDirection = 0;
        int blockedDirection = 0;
        Trade trade = null;
        for (int i = 0; i < length; i++) {
            int wantedDirection = (int) Math.signum(requested[i]);
            if (blockedDirection != 0 && wantedDirection != blockedDirection) {
                blockedDirection = 0;
            }
            if (blockedDirection != 0) {
                out[i] = 0;
                currentDirection = 0;
                trade = null;
                continue;
            }
            if (wantedDirection != currentDirection) {
                currentDirection = wantedDirection;
                trade = null;
                if (currentDirection != 0) {
                    Bars bars = currentDirection > 0 ? longBars : shortBars;
                    double entry = bars.close()[Math.max(i - 1, 0)];
                    if (entry > 0) {
                        trade = new Trade(currentDirection > 0 ? 1 : shortSign, entry, config);
                    }
                }
            }
            if (currentDirection == 0 || trade == null) {
                continue;
            }
            Bars bars = currentDirection > 0 ? longBars : shortBars;
            double close = bars.close()[i];
            double high = valid(bars.high()[i]) ? bars.high()[i] : close;
            double low = valid(bars.low()[i]) ? bars.low()[i] : close;
            double open = valid(bars.open()[i]) ? bars.open()[i] : Double.NaN;
            double fill = trade.exitInside(open, high, low);
            if (!Double.isNaN(fill)) {
                exitPrice[i] = fill; // held until the fill: out[i] stays
                blockedDirection = currentDirection;
                currentDirection = 0;
                trade = null;
            } else {
                trade.afterBar(high, low);
            }
        }
        return new Result(out, exitPrice);
    }

    /** The trail of TRAILING and FIXED_THEN_TRAIL in percent: its own, else the stop loss. */
    private static double trail(BacktestConfig config) {
        return config.trailingStopPct > 0 ? config.trailingStopPct : config.stopLossPct;
    }

    private static boolean valid(double price) {
        return price > 0 && !Double.isInfinite(price);
    }

    /** One open trade's stop and target. {@code side} +1 profits when the price rises, -1 when it falls. */
    private static final class Trade {
        private final int side;
        private double stop = Double.NaN;
        private double target = Double.NaN;
        private double best;
        private double trailFraction = Double.NaN; // trailing now, as a fraction
        private double trailTrigger = Double.NaN; // where trailing starts (FIXED_THEN_TRAIL, TRAIL_AFTER_TARGET)
        private double trailAfterTrigger = Double.NaN;

        Trade(int side, double entry, BacktestConfig config) {
            this.side = side;
            this.best = entry;
            double stopLoss = config.stopLossPct / 100.0;
            double trail = trail(config) / 100.0;
            switch (config.stopMode) {
                case FIXED -> stop = stopLoss > 0 ? loss(entry, stopLoss) : Double.NaN;
                case TRAILING -> {
                    trailFraction = trail;
                    stop = loss(entry, trail);
                }
                case FIXED_THEN_TRAIL -> {
                    stop = stopLoss > 0 ? loss(entry, stopLoss) : Double.NaN;
                    trailTrigger = profit(entry, config.trailActivationPct / 100.0);
                    trailAfterTrigger = trail;
                }
            }
            double takeProfit = config.takeProfitPct / 100.0;
            switch (config.takeProfitMode) {
                case FIXED -> target = takeProfit > 0 ? profit(entry, takeProfit) : Double.NaN;
                case NONE -> target = Double.NaN;
                case TRAIL_AFTER_TARGET -> {
                    trailTrigger = profit(entry, takeProfit);
                    trailAfterTrigger = config.lockInTrailingPct / 100.0;
                }
            }
        }

        /** The fill if the stop or the target is reached inside this bar; NaN when neither is. */
        double exitInside(double open, double high, double low) {
            if (!Double.isNaN(stop)) {
                if (!Double.isNaN(open) && beyondStop(open)) {
                    return open;
                }
                if (beyondStop(side > 0 ? low : high)) {
                    return stop;
                }
            }
            if (!Double.isNaN(target)) {
                if (!Double.isNaN(open) && beyondTarget(open)) {
                    return open;
                }
                if (beyondTarget(side > 0 ? high : low)) {
                    return target;
                }
            }
            return Double.NaN;
        }

        /** After a bar the trade survived: the best price, trailing start and the trailing stop move. */
        void afterBar(double high, double low) {
            double favourable = side > 0 ? high : low;
            best = side > 0 ? Math.max(best, high) : Math.min(best, low);
            if (!Double.isNaN(trailTrigger) && (side > 0 ? favourable >= trailTrigger : favourable <= trailTrigger)) {
                trailFraction = trailAfterTrigger;
                tighten(loss(trailTrigger, trailFraction));
                trailTrigger = Double.NaN;
            }
            if (!Double.isNaN(trailFraction)) {
                tighten(loss(best, trailFraction));
            }
        }

        /** Moves the stop to {@code candidate} only if that is better for the trade. */
        private void tighten(double candidate) {
            if (Double.isNaN(stop)) {
                stop = candidate;
            } else {
                stop = side > 0 ? Math.max(stop, candidate) : Math.min(stop, candidate);
            }
        }

        private boolean beyondStop(double price) {
            return side > 0 ? price <= stop : price >= stop;
        }

        private boolean beyondTarget(double price) {
            return side > 0 ? price >= target : price <= target;
        }

        private double loss(double price, double fraction) {
            return price * (1 - side * fraction);
        }

        private double profit(double price, double fraction) {
            return price * (1 + side * fraction);
        }
    }
}
