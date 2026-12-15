package com.quant.finance.decision.engine;

import static org.junit.jupiter.api.Assertions.*;

import com.quant.finance.decision.strategy.BarSeries;
import com.quant.finance.decision.strategy.TradingStrategy;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.function.ToDoubleFunction;
import org.junit.jupiter.api.Test;

class BacktesterIntradayTest {

    private static final LocalDate DAY_ONE = LocalDate.of(2026, 3, 10);
    private static final LocalDate DAY_TWO = LocalDate.of(2026, 3, 11);

    /** One-minute bars 09:00–16:59 New York on each day: premarket, regular hours and after hours. */
    private static Instant[] minuteBars(LocalDate... days) {
        List<Instant> out = new ArrayList<>();
        for (LocalDate day : days) {
            for (LocalTime time = LocalTime.of(9, 0); time.isBefore(LocalTime.of(17, 0)); time = time.plusMinutes(1)) {
                out.add(LocalDateTime.of(day, time)
                        .atZone(MarketSession.NEW_YORK)
                        .toInstant());
            }
        }
        return out.toArray(new Instant[0]);
    }

    private static BarSeries series(String symbol, Instant[] dates, ToDoubleFunction<Integer> close) {
        int length = dates.length;
        double[] closes = new double[length];
        for (int i = 0; i < length; i++) {
            closes[i] = close.applyAsDouble(i);
        }
        double[] volume = new double[length];
        Arrays.fill(volume, 1000);
        return new BarSeries(symbol, dates, closes, closes.clone(), closes.clone(), closes.clone(), volume);
    }

    /** A random walk, so every bar moves and leaked overnight or premarket P&L would show. */
    private static BarSeries walk(String symbol, Instant[] dates, long seed) {
        Random random = new Random(seed);
        double[] price = {100};
        return series(symbol, dates, i -> price[0] *= 1 + (random.nextDouble() - 0.5) * 0.004);
    }

    private static TradingStrategy constant(double target) {
        return new TradingStrategy() {
            public String name() {
                return "constant";
            }

            public String category() {
                return "test";
            }

            public String direction() {
                return "long_short";
            }

            public String description() {
                return "test";
            }

            public Map<String, Double> defaultParams() {
                return Map.of();
            }

            public double[] generateSignals(BarSeries bars, Map<String, Double> params) {
                double[] out = new double[bars.size()];
                Arrays.fill(out, target);
                return out;
            }
        };
    }

    /** Long before noon, short after it: one move between legs a day. */
    private static TradingStrategy longMorningShortAfternoon() {
        return new TradingStrategy() {
            public String name() {
                return "morning_afternoon";
            }

            public String category() {
                return "test";
            }

            public String direction() {
                return "long_short";
            }

            public String description() {
                return "test";
            }

            public Map<String, Double> defaultParams() {
                return Map.of();
            }

            public double[] generateSignals(BarSeries bars, Map<String, Double> params) {
                double[] out = new double[bars.size()];
                for (int i = 0; i < out.length; i++) {
                    out[i] = MarketSession.minutesSinceOpen(bars.date[i]) < 150 ? 1 : -1;
                }
                return out;
            }
        };
    }

    private static BacktestConfig.Builder config() {
        return BacktestConfig.builder()
                .capital(100_000)
                .commissionBps(1)
                .slippageBps(2)
                .allowShort(true)
                .execLag(1)
                .positionSize(1);
    }

    private static double totalReturn(BacktestOutput output) {
        return output.equity[output.equity.length - 1] / 100_000 - 1;
    }

    private static double sumTrades(BacktestOutput output) {
        return output.trades.stream().mapToDouble(trade -> trade.returnPct).sum();
    }

    private static Instant ny(LocalDate day, int hour, int minute) {
        return LocalDateTime.of(day, LocalTime.of(hour, minute))
                .atZone(MarketSession.NEW_YORK)
                .toInstant();
    }

    @Test
    void intradayOnlyOpensAndClosesOneTradePerDayInsideTheSession() {
        BarSeries bars = walk("QQQ", minuteBars(DAY_ONE, DAY_TWO), 1);
        BacktestOutput output = new Backtester(false)
                .runSingle(bars, constant(1), null, config().intradayOnly(true).build());

        assertEquals(2, output.trades.size(), "an always-long strategy still gets one trade per day");
        for (TradeResult trade : output.trades) {
            LocalDate day = MarketSession.tradingDay(trade.entryDate);
            assertEquals(ny(day, 9, 31), trade.entryDate, "first held bar");
            assertEquals(ny(day, 15, 55), trade.exitDate, "flat from the 15:55 bar on");
            assertFalse(trade.open);
        }
        assertEquals(totalReturn(output), sumTrades(output), 1e-9);
    }

    @Test
    void intradayOnlyIsOffByDefaultSoExistingRunsAreUnchanged() {
        BarSeries bars = walk("QQQ", minuteBars(DAY_ONE, DAY_TWO), 2);
        BacktestOutput output = new Backtester(false).runSingle(bars, constant(1), null, config().build());

        assertEquals(1, output.trades.size(), "held straight through both days, overnight included");
        assertTrue(output.trades.get(0).open);
    }

    @Test
    void leveragedRunHoldsTheLongLegForLongAndTheInverseLegForShort() {
        Instant[] dates = minuteBars(DAY_ONE);
        BarSeries qqq = walk("QQQ", dates, 3);
        BarSeries tqqq = walk("TQQQ", dates, 4);
        BarSeries sqqq = walk("SQQQ", dates, 5);
        BacktestOutput output = new Backtester(false)
                .runLeveraged(
                        qqq,
                        tqqq,
                        sqqq,
                        longMorningShortAfternoon(),
                        null,
                        config().intradayOnly(true).build());

        assertEquals(List.of("QQQ", "TQQQ", "SQQQ"), output.symbols);
        assertEquals(2, output.trades.size());
        TradeResult morning = output.trades.get(0);
        TradeResult afternoon = output.trades.get(1);
        assertEquals("TQQQ", morning.symbol);
        assertEquals("LONG", morning.side);
        assertEquals("SQQQ", afternoon.symbol);
        assertEquals("LONG", afternoon.side, "the inverse ETF is bought, never sold short");
        assertEquals(morning.exitDate, afternoon.entryDate, "switches legs on the same bar");
        assertEquals(ny(DAY_ONE, 15, 55), afternoon.exitDate);
        assertEquals(totalReturn(output), sumTrades(output), 1e-9, "trades add up to the equity curve");
    }

    @Test
    void leveragedProfitComesFromTheTradedLegNotTheSignal() {
        Instant[] dates = minuteBars(DAY_ONE);
        BarSeries qqq = series("QQQ", dates, i -> 100); // flat: trading it would earn nothing
        BarSeries tqqq = series("TQQQ", dates, i -> 50 * Math.pow(1.0001, i));
        BarSeries sqqq = series("SQQQ", dates, i -> 20 * Math.pow(0.9999, i));
        BacktestConfig free =
                config().commissionBps(0).slippageBps(0).intradayOnly(true).build();

        BacktestOutput longRun = new Backtester(false).runLeveraged(qqq, tqqq, sqqq, constant(1), null, free);
        BacktestOutput shortRun = new Backtester(false).runLeveraged(qqq, tqqq, sqqq, constant(-1), null, free);

        int heldBars = 15 * 60 + 55 - (9 * 60 + 31); // 09:31 through 15:54
        assertEquals(heldBars * 0.0001, totalReturn(longRun), 1e-9, "TQQQ rose");
        assertEquals(heldBars * -0.0001, totalReturn(shortRun), 1e-9, "SQQQ fell, so holding it lost");
    }

    @Test
    void movingBetweenLegsPaysCostsOnBoth() {
        Instant[] dates = minuteBars(DAY_ONE);
        BarSeries flat = series("QQQ", dates, i -> 100);
        BarSeries flatLong = series("TQQQ", dates, i -> 50);
        BarSeries flatShort = series("SQQQ", dates, i -> 20);
        BacktestOutput output = new Backtester(false)
                .runLeveraged(
                        flat,
                        flatLong,
                        flatShort,
                        longMorningShortAfternoon(),
                        null,
                        config().intradayOnly(true).build());

        // buy TQQQ, sell TQQQ + buy SQQQ, sell SQQQ: four sides at 3 bps on unchanged prices
        assertEquals(-4 * 0.0003, totalReturn(output), 1e-12);
    }

    @Test
    void leveragedRunUsesOnlyBarsAllThreeSymbolsHave() {
        Instant[] dates = minuteBars(DAY_ONE);
        Instant[] fewer = Arrays.copyOfRange(dates, 0, dates.length - 60);
        BacktestOutput output = new Backtester(false)
                .runLeveraged(
                        walk("QQQ", dates, 6),
                        walk("TQQQ", fewer, 7),
                        walk("SQQQ", dates, 8),
                        constant(1),
                        null,
                        config().build());

        assertEquals(fewer.length, output.dates.length);
    }

    @Test
    void stopLossOnTheInverseLegIsMeasuredOnItsOwnPrice() {
        Instant[] dates = minuteBars(DAY_ONE);
        BarSeries qqq = series("QQQ", dates, i -> 100);
        BarSeries tqqq = series("TQQQ", dates, i -> 50);
        BarSeries sqqq = series("SQQQ", dates, i -> 20 * Math.pow(0.999, i)); // falls 0.1% a bar
        BacktestOutput output = new Backtester(false)
                .runLeveraged(
                        qqq,
                        tqqq,
                        sqqq,
                        constant(-1),
                        null,
                        config().commissionBps(0)
                                .slippageBps(0)
                                .stopLossPct(1)
                                .intradayOnly(true)
                                .build());

        assertEquals(1, output.trades.size());
        TradeResult trade = output.trades.get(0);
        assertEquals("SQQQ", trade.symbol);
        assertTrue(trade.bars < 15, "stopped out after about 1% loss on SQQQ, not held all day: " + trade.bars);
        assertTrue(trade.netReturn < -0.009 && trade.netReturn > -0.012, "lost about 1%: " + trade.netReturn);
    }
}
