package com.quant.finance.decision.strategy.impl;

import static org.junit.jupiter.api.Assertions.*;

import com.quant.finance.decision.engine.BacktestConfig;
import com.quant.finance.decision.engine.BacktestOutput;
import com.quant.finance.decision.engine.Backtester;
import com.quant.finance.decision.engine.MarketSession;
import com.quant.finance.decision.strategy.BarSeries;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.ToDoubleFunction;
import org.junit.jupiter.api.Test;

class IntradayStrategiesTest {

    private static final LocalDate MONDAY = LocalDate.of(2026, 2, 2);

    /** Builds bars one day at a time; each bar's open, high and low equal its close unless set. */
    private static final class Bars {
        final List<Instant> date = new ArrayList<>();
        final List<double[]> ohlcv = new ArrayList<>();

        /** Bars every {@code step} minutes from {@code from} until {@code to}, closing at {@code price.apply(minutes since open)}. */
        Bars day(LocalDate day, LocalTime from, LocalTime to, int step, ToDoubleFunction<Integer> price) {
            for (LocalTime time = from; time.isBefore(to); time = time.plusMinutes(step)) {
                Instant instant = LocalDateTime.of(day, time)
                        .atZone(MarketSession.NEW_YORK)
                        .toInstant();
                int minute = (int) MarketSession.minutesSinceOpen(instant);
                double close = price.applyAsDouble(minute);
                date.add(instant);
                ohlcv.add(new double[] {close, close, close, close, 1000});
            }
            return this;
        }

        Bars regularDay(LocalDate day, ToDoubleFunction<Integer> price) {
            return day(day, LocalTime.of(9, 30), LocalTime.of(16, 0), 1, price);
        }

        /** Overrides the open, high and low of the bar at {@code minute} on {@code day}. */
        Bars shape(LocalDate day, int hour, int minute, double open, double high, double low) {
            Instant instant = LocalDateTime.of(day, LocalTime.of(hour, minute))
                    .atZone(MarketSession.NEW_YORK)
                    .toInstant();
            double[] bar = ohlcv.get(date.indexOf(instant));
            bar[0] = open;
            bar[1] = high;
            bar[2] = low;
            return this;
        }

        BarSeries build() {
            int length = date.size();
            double[][] columns = new double[5][length];
            for (int i = 0; i < length; i++) {
                for (int c = 0; c < 5; c++) {
                    columns[c][i] = ohlcv.get(i)[c];
                }
            }
            return new BarSeries(
                    "QQQ", date.toArray(new Instant[0]), columns[0], columns[1], columns[2], columns[3], columns[4]);
        }
    }

    private static int at(BarSeries bars, LocalDate day, int hour, int minute) {
        Instant instant = LocalDateTime.of(day, LocalTime.of(hour, minute))
                .atZone(MarketSession.NEW_YORK)
                .toInstant();
        for (int i = 0; i < bars.size(); i++) {
            if (bars.date[i].equals(instant)) {
                return i;
            }
        }
        throw new AssertionError("no bar at " + instant);
    }

    private static LocalDate weekday(int count) {
        LocalDate day = MONDAY;
        for (int added = 0; added < count; ) {
            day = day.plusDays(1);
            if (day.getDayOfWeek().getValue() <= 5) {
                added++;
            }
        }
        return day;
    }

    // ---- opening range breakout -----------------------------------------------------------------

    /** Opens at 100, rises to 100.4 over the first five minutes, then drifts as {@code after} says. */
    private static Bars upOpening(ToDoubleFunction<Integer> after) {
        return new Bars()
                .day(MONDAY, LocalTime.of(8, 0), LocalTime.of(9, 30), 1, minute -> 99)
                .regularDay(MONDAY, minute -> minute < 5 ? 100 + minute * 0.1 : after.applyAsDouble(minute))
                .shape(MONDAY, 9, 30, 100, 100, 99.9);
    }

    @Test
    void orbGoesWithAnUpOpeningRangeFromItsLastBarToTheClose() {
        BarSeries bars = upOpening(minute -> 100.5).build();
        double[] signal = new OpeningRangeBreakout().generateSignals(bars, null);

        assertEquals(0, signal[at(bars, MONDAY, 9, 0)], "premarket");
        assertEquals(0, signal[at(bars, MONDAY, 9, 33)], "range not finished");
        assertEquals(1, signal[at(bars, MONDAY, 9, 34)], "decided at the range's last close");
        assertEquals(1, signal[at(bars, MONDAY, 15, 59)]);
    }

    @Test
    void orbStopsAtTheFarSideOfTheRangeAndStaysFlat() {
        BarSeries bars =
                upOpening(minute -> minute >= 90 && minute < 100 ? 99.9 : 100.6).build();
        double[] signal = new OpeningRangeBreakout().generateSignals(bars, null);

        assertEquals(1, signal[at(bars, MONDAY, 10, 59)]);
        assertEquals(0, signal[at(bars, MONDAY, 11, 0)], "closed at the range low, 99.9");
        assertEquals(0, signal[at(bars, MONDAY, 12, 0)], "no re-entry after the stop");
    }

    @Test
    void orbTakesProfitAtTheTargetMultipleOfTheRange() {
        // range 99.9..100.4 = 0.5, entry 100.4, target at 1 range = 100.9
        BarSeries bars = upOpening(minute -> minute >= 60 ? 101 : 100.5).build();
        double[] signal = new OpeningRangeBreakout().generateSignals(bars, Map.of("targetMultiple", 1.0));

        assertEquals(1, signal[at(bars, MONDAY, 10, 29)]);
        assertEquals(0, signal[at(bars, MONDAY, 10, 30)]);
        assertEquals(0, signal[at(bars, MONDAY, 15, 0)]);
    }

    @Test
    void orbShortsADownOpeningRangeAndStartsEachDayFlat() {
        LocalDate tuesday = weekday(1);
        BarSeries bars = upOpening(minute -> 100.5)
                .regularDay(tuesday, minute -> minute < 5 ? 100 - minute * 0.1 : 99.5)
                .build();
        double[] signal = new OpeningRangeBreakout().generateSignals(bars, null);

        assertEquals(1, signal[at(bars, MONDAY, 15, 59)]);
        assertEquals(0, signal[at(bars, tuesday, 9, 30)], "yesterday's position is not carried");
        assertEquals(-1, signal[at(bars, tuesday, 9, 34)]);
    }

    @Test
    void orbOnFiveMinuteBarsDecidesOnTheFirstBar() {
        BarSeries bars = new Bars()
                .day(MONDAY, LocalTime.of(9, 30), LocalTime.of(16, 0), 5, minute -> minute == 0 ? 100.4 : 100.5)
                .shape(MONDAY, 9, 30, 100, 100.4, 99.9)
                .build();
        double[] signal = new OpeningRangeBreakout().generateSignals(bars, null);

        assertEquals(1, signal[at(bars, MONDAY, 9, 30)]);
        assertEquals(1, signal[at(bars, MONDAY, 15, 55)]);
    }

    // ---- noise boundary ---------------------------------------------------------------------------

    /** 14 quiet days (open 100, every close 100.1: a 0.1% move at every minute), then {@code today}. */
    private static BarSeries quietHistoryThen(ToDoubleFunction<Integer> today) {
        Bars bars = new Bars();
        for (int d = 0; d < 14; d++) {
            LocalDate day = weekday(d);
            bars.regularDay(day, minute -> 100.1).shape(day, 9, 30, 100, 100.1, 100);
        }
        LocalDate testDay = weekday(14);
        return bars.regularDay(testDay, today)
                .shape(testDay, 9, 30, 100, 100, 100)
                .build();
    }

    @Test
    void noiseBoundaryEntersAboveTheUpperBandOnlyAtTheHalfHourAndExitsBelowIt() {
        // upper = max(open 100, previous close 100.1) * 1.001 = 100.2001
        BarSeries bars = quietHistoryThen(minute -> minute < 15 ? 100 : minute < 150 ? 100.5 : 100.15);
        double[] signal = new NoiseBoundaryMomentum().generateSignals(bars, null);
        LocalDate testDay = weekday(14);

        assertEquals(0, signal[at(bars, testDay, 9, 58)], "above the band, but no check until 10:00");
        assertEquals(1, signal[at(bars, testDay, 9, 59)], "checked at the 10:00 boundary");
        assertEquals(1, signal[at(bars, testDay, 11, 58)]);
        assertEquals(1, signal[at(bars, testDay, 12, 28)], "back under the band, but the next check is 12:30");
        assertEquals(0, signal[at(bars, testDay, 12, 29)]);
    }

    @Test
    void noiseBoundaryShortsBelowTheLowerBand() {
        // lower = min(100, 100.1) * 0.999 = 99.9
        BarSeries bars = quietHistoryThen(minute -> minute < 15 ? 100 : 99.5);
        double[] signal = new NoiseBoundaryMomentum().generateSignals(bars, null);

        assertEquals(-1, signal[at(bars, weekday(14), 9, 59)]);
    }

    @Test
    void noiseBoundaryWaitsForEnoughHistory() {
        BarSeries bars = new Bars().regularDay(MONDAY, minute -> 105).build();
        double[] signal = new NoiseBoundaryMomentum().generateSignals(bars, null);

        for (double value : signal) {
            assertEquals(0, value);
        }
    }

    // ---- last half hour ---------------------------------------------------------------------------

    @Test
    void lastHalfHourGoesWithTheDaysMoveFromThePreviousClose() {
        LocalDate tuesday = weekday(1);
        BarSeries bars = new Bars()
                .regularDay(MONDAY, minute -> 100)
                .regularDay(tuesday, minute -> 101)
                .build();
        double[] signal = new LastHalfHourMomentum().generateSignals(bars, null);

        assertEquals(0, signal[at(bars, tuesday, 15, 28)]);
        assertEquals(1, signal[at(bars, tuesday, 15, 29)], "decided at the 15:30 boundary");
        assertEquals(1, signal[at(bars, tuesday, 15, 59)]);
    }

    @Test
    void lastHalfHourShortsADownDayAndSkipsSmallMoves() {
        LocalDate tuesday = weekday(1);
        BarSeries bars = new Bars()
                .regularDay(MONDAY, minute -> 100)
                .regularDay(tuesday, minute -> 99)
                .build();

        assertEquals(-1, new LastHalfHourMomentum().generateSignals(bars, null)[at(bars, tuesday, 15, 45)]);
        double[] filtered = new LastHalfHourMomentum().generateSignals(bars, Map.of("minMovePct", 2.0));
        assertEquals(0, filtered[at(bars, tuesday, 15, 45)], "a 1% move is under the 2% threshold");
    }

    @Test
    void lastHalfHourSkipsHalfDays() {
        LocalDate wednesday = LocalDate.of(2026, 11, 25);
        LocalDate halfDay = LocalDate.of(2026, 11, 27);
        BarSeries bars = new Bars()
                .regularDay(wednesday, minute -> 100)
                .day(halfDay, LocalTime.of(9, 30), LocalTime.of(13, 0), 1, minute -> 103)
                .build();
        double[] signal = new LastHalfHourMomentum().generateSignals(bars, null);

        for (double value : signal) {
            assertEquals(0, value);
        }
    }

    // ---- through the leveraged backtest ---------------------------------------------------------

    @Test
    void anOrbDayTradedThroughTheLongLegEarnsItsMove() {
        BarSeries qqq = upOpening(minute -> 100.5).build();
        Bars leg = new Bars().day(MONDAY, LocalTime.of(8, 0), LocalTime.of(9, 30), 1, minute -> 50);
        BarSeries tqqq =
                renamed(leg.regularDay(MONDAY, minute -> minute <= 4 ? 50 : 51).build(), "TQQQ");
        BarSeries sqqq = renamed(
                new Bars()
                        .day(MONDAY, LocalTime.of(8, 0), LocalTime.of(9, 30), 1, minute -> 20)
                        .regularDay(MONDAY, minute -> 20)
                        .build(),
                "SQQQ");
        BacktestConfig config = BacktestConfig.builder()
                .commissionBps(0)
                .slippageBps(0)
                .intradayOnly(true)
                .build();

        BacktestOutput output =
                new Backtester(false).runLeveraged(qqq, tqqq, sqqq, new OpeningRangeBreakout(), null, config);

        assertEquals(1, output.trades.size());
        assertEquals("TQQQ", output.trades.get(0).symbol);
        assertEquals(51.0 / 50 - 1, output.trades.get(0).netReturn, 1e-12, "bought at 50 on the 09:34 close");
    }

    private static BarSeries renamed(BarSeries bars, String symbol) {
        return new BarSeries(symbol, bars.date, bars.open, bars.high, bars.low, bars.close, bars.volume);
    }

    @Test
    void theCatalogRegistersAllThreeAsIntraday() {
        for (String name : List.of("orb", "noise_boundary", "last_half_hour")) {
            assertTrue(
                    StrategyCatalog.all().stream()
                            .anyMatch(strategy -> strategy.name().equals(name)
                                    && strategy.category().equals("intraday")),
                    name);
        }
    }
}
