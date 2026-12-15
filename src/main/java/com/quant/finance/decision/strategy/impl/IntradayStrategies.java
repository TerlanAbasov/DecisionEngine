package com.quant.finance.decision.strategy.impl;

import com.quant.finance.decision.strategy.AbstractStrategy;
import com.quant.finance.decision.strategy.BarSeries;
import com.quant.finance.decision.strategy.IntradayContext;
import java.util.Arrays;
import java.util.Map;

/*
 * Intraday strategies for a leveraged ETF pair (signal on QQQ, traded through TQQQ / SQQQ). They hold nothing outside regular hours
 * and start every day flat; run them with intradayOnly so the backtester also closes before the bell. A signal at bar i is acted on
 * at bar i's close (execLag 1), so every decision below uses bar i's close at the latest.
 */

/**
 * Opening range breakout: the direction of the first {@code rangeMinutes} decides the day — long if the range closed above the day's
 * open, short if below. The stop is the far side of the range; an optional target sits {@code targetMultiple} ranges away.
 * After the stop or the target the strategy stays flat for the rest of the day. Stops and targets are checked on bar closes.
 */
class OpeningRangeBreakout extends AbstractStrategy {
    public String name() {
        return "orb";
    }

    public String category() {
        return "intraday";
    }

    public String direction() {
        return "long_short";
    }

    public String description() {
        return "Opening range breakout: trade the direction of the first N minutes, stop at the far side of the range, flat by"
                + " the close.";
    }

    public Map<String, Double> defaultParams() {
        return Map.of("rangeMinutes", 5.0, "targetMultiple", 10.0);
    }

    public double[] generateSignals(BarSeries bars, Map<String, Double> params) {
        int rangeMinutes = Math.max(1, intParam(params, "rangeMinutes"));
        double targetMultiple = param(params, "targetMultiple");
        IntradayContext context = IntradayContext.of(bars);
        int length = bars.size();
        double[] signal = new double[length];
        int currentDay = -1;
        int state = 0;
        boolean decided = false;
        double rangeHigh = 0;
        double rangeLow = 0;
        double target = Double.NaN;
        for (int i = 0; i < length; i++) {
            if (!context.regular[i]) {
                continue;
            }
            if (context.day[i] != currentDay) {
                currentDay = context.day[i];
                state = 0;
                decided = false;
                rangeHigh = Double.NEGATIVE_INFINITY;
                rangeLow = Double.POSITIVE_INFINITY;
                target = Double.NaN;
            }
            double close = bars.close[i];
            if (!decided) {
                if (context.minutesSinceOpen[i] < rangeMinutes) {
                    rangeHigh = Math.max(rangeHigh, bars.high[i]);
                    rangeLow = Math.min(rangeLow, bars.low[i]);
                    if (context.endsOnMultipleOf(i, rangeMinutes)) {
                        decided = true;
                        state = (int) Math.signum(close - context.dayOpen[i]);
                        double range = rangeHigh - rangeLow;
                        target = targetMultiple > 0 && range > 0 ? close + state * targetMultiple * range : Double.NaN;
                    }
                } else {
                    decided = true; // the day's data began after the range: no trade
                }
            } else if (state == 1 && (close <= rangeLow || (!Double.isNaN(target) && close >= target))) {
                state = 0;
            } else if (state == -1 && (close >= rangeHigh || (!Double.isNaN(target) && close <= target))) {
                state = 0;
            }
            signal[i] = state;
        }
        return clean(signal);
    }
}

/**
 * Noise-boundary momentum (after Zarattini, Aziz and Barbon, 2024). Each minute of the day gets a "noise" width: the average
 * distance from the day's open at that minute over the last {@code lookbackDays} days. Bands sit that far (times
 * {@code bandMultiplier}) above max(open, previous close) and below min(open, previous close). Every {@code checkMinutes} the strategy
 * goes long above the upper band or short below the lower one, and exits when price falls back through the band or the session VWAP,
 * whichever is tighter.
 */
class NoiseBoundaryMomentum extends AbstractStrategy {
    private static final int SESSION_MINUTES = 390;

    public String name() {
        return "noise_boundary";
    }

    public String category() {
        return "intraday";
    }

    public String direction() {
        return "long_short";
    }

    public String description() {
        return "Intraday momentum: trade breakouts beyond the typical move from the open for this time of day, VWAP trailing"
                + " stop, flat by the close.";
    }

    public Map<String, Double> defaultParams() {
        return Map.of("lookbackDays", 14.0, "bandMultiplier", 1.0, "checkMinutes", 30.0);
    }

    public double[] generateSignals(BarSeries bars, Map<String, Double> params) {
        int lookbackDays = Math.max(1, intParam(params, "lookbackDays"));
        double bandMultiplier = param(params, "bandMultiplier");
        int checkMinutes = Math.max(1, intParam(params, "checkMinutes"));
        IntradayContext context = IntradayContext.of(bars);
        int length = bars.size();
        int days = length == 0 ? 0 : context.day[length - 1] + 1;
        double[][] moveFromOpen = new double[days][SESSION_MINUTES];
        for (double[] dayMoves : moveFromOpen) {
            Arrays.fill(dayMoves, Double.NaN);
        }
        for (int i = 0; i < length; i++) {
            int minute = context.minutesSinceOpen[i];
            if (context.regular[i] && minute < SESSION_MINUTES && context.dayOpen[i] > 0) {
                moveFromOpen[context.day[i]][minute] = Math.abs(bars.close[i] / context.dayOpen[i] - 1);
            }
        }
        int minimumDays = (lookbackDays + 1) / 2;
        double[] signal = new double[length];
        int currentDay = -1;
        int state = 0;
        for (int i = 0; i < length; i++) {
            if (!context.regular[i]) {
                continue;
            }
            if (context.day[i] != currentDay) {
                currentDay = context.day[i];
                state = 0;
            }
            if (context.endsOnMultipleOf(i, checkMinutes)) {
                int minute = Math.min(context.minutesSinceOpen[i], SESSION_MINUTES - 1);
                double sum = 0;
                int count = 0;
                for (int past = currentDay - 1; past >= 0 && past >= currentDay - lookbackDays; past--) {
                    double move = moveFromOpen[past][minute];
                    if (!Double.isNaN(move)) {
                        sum += move;
                        count++;
                    }
                }
                if (count < minimumDays) {
                    state = 0;
                } else {
                    double noise = bandMultiplier * sum / count;
                    double open = context.dayOpen[i];
                    double previousClose = Double.isNaN(context.previousClose[i]) ? open : context.previousClose[i];
                    double upper = Math.max(open, previousClose) * (1 + noise);
                    double lower = Math.min(open, previousClose) * (1 - noise);
                    double close = bars.close[i];
                    double vwap = context.vwap[i];
                    if (state == 1 && close < Math.max(upper, vwap)) {
                        state = 0;
                    } else if (state == -1 && close > Math.min(lower, vwap)) {
                        state = 0;
                    }
                    if (state == 0) {
                        state = close > upper ? 1 : close < lower ? -1 : 0;
                    }
                }
            }
            signal[i] = state;
        }
        return clean(signal);
    }
}

/**
 * Last-half-hour momentum (after Gao, Han, Li and Zhou, 2018; leveraged-ETF rebalancing near the close adds to it): at
 * {@code entryMinute} after the open (360 = 15:30), go with the day's move since the previous close if it exceeds
 * {@code minMovePct}, and hold to the close. Needs flatBeforeCloseMinutes 0 to hold the whole half hour. Half days never reach 15:30
 * and are skipped.
 */
class LastHalfHourMomentum extends AbstractStrategy {
    public String name() {
        return "last_half_hour";
    }

    public String category() {
        return "intraday";
    }

    public String direction() {
        return "long_short";
    }

    public String description() {
        return "Last half hour: at 15:30 go with the day's move since the previous close and hold to the close.";
    }

    public Map<String, Double> defaultParams() {
        return Map.of("entryMinute", 360.0, "minMovePct", 0.0);
    }

    public double[] generateSignals(BarSeries bars, Map<String, Double> params) {
        int entryMinute = Math.max(1, intParam(params, "entryMinute"));
        double minMove = param(params, "minMovePct") / 100.0;
        IntradayContext context = IntradayContext.of(bars);
        int length = bars.size();
        double[] signal = new double[length];
        int currentDay = -1;
        int state = 0;
        for (int i = 0; i < length; i++) {
            if (!context.regular[i]) {
                continue;
            }
            if (context.day[i] != currentDay) {
                currentDay = context.day[i];
                state = 0;
            }
            // the first multiple of entryMinute after the open is entryMinute itself
            if (state == 0 && context.minutesSinceOpen[i] < entryMinute && context.endsOnMultipleOf(i, entryMinute)) {
                double base = Double.isNaN(context.previousClose[i]) ? context.dayOpen[i] : context.previousClose[i];
                double move = base > 0 ? bars.close[i] / base - 1 : 0;
                state = Math.abs(move) > minMove ? (int) Math.signum(move) : 0;
            }
            signal[i] = state;
        }
        return clean(signal);
    }
}
