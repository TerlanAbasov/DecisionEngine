package com.quant.finance.decision.strategy;

import com.quant.finance.decision.engine.MarketSession;
import java.time.LocalDate;
import java.util.Arrays;

/**
 * Per-bar regular-session facts for intraday strategies: whether the bar is in regular hours, which trading day it belongs to,
 * minutes from 09:30, the day's opening price, the previous day's regular close and the session VWAP. Bars outside regular hours
 * have {@code regular[i] == false}; their day fields are still set, their prices are NaN.
 */
public final class IntradayContext {

    public final boolean[] regular;
    /** 0 for the first trading day in the series, then +1 per new New York date. */
    public final int[] day;
    /** Minutes from 09:30 New York to the bar's open. */
    public final int[] minutesSinceOpen;
    /** Open of the day's first regular bar (NaN before it and outside regular hours). */
    public final double[] dayOpen;
    /** Close of the previous trading day's last regular bar (NaN on the first day). */
    public final double[] previousClose;
    /** Volume-weighted typical price from the day's open through this bar (NaN outside regular hours). */
    public final double[] vwap;
    /** True on a regular bar whose successor is not a regular bar of the same day: the day's last regular bar. */
    public final boolean[] lastOfDay;

    private IntradayContext(int length) {
        regular = new boolean[length];
        day = new int[length];
        minutesSinceOpen = new int[length];
        dayOpen = new double[length];
        previousClose = new double[length];
        vwap = new double[length];
        lastOfDay = new boolean[length];
    }

    public static IntradayContext of(BarSeries bars) {
        int length = bars.size();
        IntradayContext context = new IntradayContext(length);
        Arrays.fill(context.dayOpen, Double.NaN);
        Arrays.fill(context.previousClose, Double.NaN);
        Arrays.fill(context.vwap, Double.NaN);
        int dayNumber = -1;
        LocalDate currentDate = null;
        double open = Double.NaN;
        double lastRegularClose = Double.NaN;
        double closeBeforeToday = Double.NaN;
        double priceVolume = 0;
        double volume = 0;
        for (int i = 0; i < length; i++) {
            LocalDate date = MarketSession.tradingDay(bars.date[i]);
            if (!date.equals(currentDate)) {
                currentDate = date;
                dayNumber++;
                closeBeforeToday = lastRegularClose;
                open = Double.NaN;
                priceVolume = 0;
                volume = 0;
            }
            context.day[i] = dayNumber;
            context.minutesSinceOpen[i] = (int) MarketSession.minutesSinceOpen(bars.date[i]);
            context.regular[i] = MarketSession.isRegular(bars.date[i]);
            if (!context.regular[i]) {
                continue;
            }
            if (Double.isNaN(open)) {
                open = bars.open[i];
            }
            context.dayOpen[i] = open;
            context.previousClose[i] = closeBeforeToday;
            double typical = (bars.high[i] + bars.low[i] + bars.close[i]) / 3;
            priceVolume += typical * bars.volume[i];
            volume += bars.volume[i];
            context.vwap[i] = volume > 0 ? priceVolume / volume : typical;
            lastRegularClose = bars.close[i];
        }
        for (int i = 0; i < length; i++) {
            context.lastOfDay[i] = context.regular[i]
                    && (i + 1 == length || !context.regular[i + 1] || context.day[i + 1] != context.day[i]);
        }
        return context;
    }

    /**
     * True when bar {@code bar} is the last regular bar before a multiple of {@code everyMinutes} after the open: its close is the
     * decision time (e.g. 10:00, 10:30 … for every 30 minutes). Uses only the next bar's timestamp, never its prices.
     */
    public boolean endsOnMultipleOf(int bar, int everyMinutes) {
        if (!regular[bar] || lastOfDay[bar] || everyMinutes <= 0) {
            return false;
        }
        int next = minutesSinceOpen[bar + 1];
        return next > 0 && Math.floorDiv(next, everyMinutes) != Math.floorDiv(minutesSinceOpen[bar], everyMinutes);
    }
}
