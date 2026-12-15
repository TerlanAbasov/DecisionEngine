package com.quant.finance.decision.engine;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.zone.ZoneRules;

/**
 * US equity regular session (09:30–16:00 New York, weekdays) for intraday backtests. A bar's {@code date} is its open time.
 * A day's close is taken from the data (its last regular bar plus one bar width), so half days that end at 13:00 need no calendar.
 */
public final class MarketSession {

    public static final ZoneId NEW_YORK = ZoneId.of("America/New_York");

    private static final ZoneRules RULES = NEW_YORK.getRules();
    private static final int SECONDS_PER_DAY = 86_400;
    private static final int OPEN_SECOND = 9 * 3_600 + 30 * 60;
    private static final int CLOSE_SECOND = 16 * 3_600;
    private static final long DEFAULT_BAR_SECONDS = 60;

    private MarketSession() {}

    /** Seconds since the Unix epoch on New York's wall clock. */
    private static long localSeconds(Instant instant) {
        return instant.getEpochSecond() + RULES.getOffset(instant).getTotalSeconds();
    }

    /** True for a bar that opens inside the regular session on a weekday. */
    public static boolean isRegular(Instant barOpen) {
        long local = localSeconds(barOpen);
        long day = Math.floorDiv(local, SECONDS_PER_DAY);
        long second = Math.floorMod(local, SECONDS_PER_DAY);
        return !isWeekend(day) && second >= OPEN_SECOND && second < CLOSE_SECOND;
    }

    /** The New York calendar date a bar belongs to. */
    public static LocalDate tradingDay(Instant barOpen) {
        return LocalDate.ofEpochDay(Math.floorDiv(localSeconds(barOpen), SECONDS_PER_DAY));
    }

    /** Minutes from 09:30 New York to the bar's open (negative before the open). */
    public static long minutesSinceOpen(Instant barOpen) {
        return (Math.floorMod(localSeconds(barOpen), SECONDS_PER_DAY) - OPEN_SECOND) / 60;
    }

    /** 1970-01-01 was a Thursday: with Monday = 0, Saturday and Sunday are 5 and 6. */
    private static boolean isWeekend(long epochDay) {
        return Math.floorMod(epochDay + 3, 7) >= 5;
    }

    /**
     * Which bars may hold a position in an intraday-only backtest. A held bar earns close[i-1] → close[i], so bar i is tradable only when it
     * and the bar before it are regular bars of the same day: nothing is carried overnight or bought at a premarket price, and the
     * earliest entry is the first regular bar's close. Bars opening in the last {@code flatBeforeCloseMinutes} of the day are not tradable,
     * so every position is closed by then.
     */
    public static boolean[] tradableMask(Instant[] dates, int flatBeforeCloseMinutes) {
        int length = dates.length;
        boolean[] regular = new boolean[length];
        long[] day = new long[length];
        for (int i = 0; i < length; i++) {
            long local = localSeconds(dates[i]);
            day[i] = Math.floorDiv(local, SECONDS_PER_DAY);
            long second = Math.floorMod(local, SECONDS_PER_DAY);
            regular[i] = !isWeekend(day[i]) && second >= OPEN_SECOND && second < CLOSE_SECOND;
        }
        long barSeconds = Long.MAX_VALUE;
        for (int i = 1; i < length; i++) {
            if (regular[i] && regular[i - 1] && day[i] == day[i - 1]) {
                long gap = dates[i].getEpochSecond() - dates[i - 1].getEpochSecond();
                if (gap > 0 && gap < barSeconds) {
                    barSeconds = gap;
                }
            }
        }
        if (barSeconds == Long.MAX_VALUE) {
            barSeconds = DEFAULT_BAR_SECONDS;
        }
        long flatSeconds = Math.max(0, flatBeforeCloseMinutes) * 60L;
        boolean[] tradable = new boolean[length];
        int dayStart = 0;
        while (dayStart < length) {
            int dayEnd = dayStart;
            long lastRegularOpen = Long.MIN_VALUE;
            while (dayEnd < length && day[dayEnd] == day[dayStart]) {
                if (regular[dayEnd]) {
                    lastRegularOpen = dates[dayEnd].getEpochSecond();
                }
                dayEnd++;
            }
            long flatFrom = lastRegularOpen + barSeconds - flatSeconds;
            for (int i = Math.max(dayStart, 1); i < dayEnd; i++) {
                tradable[i] =
                        regular[i] && regular[i - 1] && day[i - 1] == day[i] && dates[i].getEpochSecond() < flatFrom;
            }
            dayStart = dayEnd;
        }
        return tradable;
    }

    /** Zeroes {@code position} wherever {@code tradable} is false, in place; returns it. */
    public static double[] restrict(double[] position, boolean[] tradable) {
        for (int i = 0; i < position.length; i++) {
            if (!tradable[i]) {
                position[i] = 0;
            }
        }
        return position;
    }
}
