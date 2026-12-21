package com.quant.finance.decision.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

import com.quant.finance.decision.config.ApplicationProperties;
import com.quant.finance.decision.data.MarketDataService;
import com.quant.finance.decision.domain.JobKind;
import com.quant.finance.decision.dto.Dtos.BacktestRequest;
import com.quant.finance.decision.dto.Dtos.LeaderboardEntryDto;
import com.quant.finance.decision.engine.Timeframe;
import com.quant.finance.decision.entity.BacktestRunEntity;
import com.quant.finance.decision.job.JobProgress;
import com.quant.finance.decision.repository.BacktestResultRepository;
import com.quant.finance.decision.repository.BacktestRunRepository;
import com.quant.finance.decision.repository.TradeRepository;
import com.quant.finance.decision.strategy.BarSeries;
import com.quant.finance.decision.strategy.TradingStrategy;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** The plan backtest runs each strategy on its own tickers only, and saves one run per strategy. */
class BacktestServicePlanTest {

    private final MarketDataService marketData = mock(MarketDataService.class);
    private final StrategyService strategies = mock(StrategyService.class);
    private final BacktestRunRepository runs = mock(BacktestRunRepository.class);
    private final List<BacktestRunEntity> saved = new ArrayList<>();
    private final ExecutorService pool = Executors.newFixedThreadPool(2);

    @AfterEach
    void tearDown() {
        pool.shutdownNow();
    }

    private BacktestService service() {
        AtomicLong ids = new AtomicLong();
        when(runs.save(any())).thenAnswer(i -> {
            BacktestRunEntity run = i.getArgument(0);
            run.setId(ids.incrementAndGet());
            saved.add(run);
            return run;
        });
        return new BacktestService(
                marketData,
                strategies,
                mock(UniverseService.class),
                mock(JsonCodec.class),
                runs,
                mock(BacktestResultRepository.class),
                mock(TradeRepository.class),
                pool,
                new ApplicationProperties());
    }

    /** Every other bar long, so each strategy trades. */
    private static TradingStrategy alternating(String name) {
        return new TradingStrategy() {
            public String name() {
                return name;
            }

            public String category() {
                return "trend";
            }

            public String direction() {
                return "long_short";
            }

            public String description() {
                return "";
            }

            public Map<String, Double> defaultParams() {
                return Map.of();
            }

            public double[] generateSignals(BarSeries bars, Map<String, Double> params) {
                double[] signal = new double[bars.size()];
                for (int i = 0; i < signal.length; i++) {
                    signal[i] = (i / 5) % 2 == 0 ? 1 : 0;
                }
                return signal;
            }
        };
    }

    /** 15-minute bars over a few sessions, drifting up. */
    private static BarSeries bars(String symbol) {
        int count = 400;
        Instant[] dates = new Instant[count];
        double[] px = new double[count];
        double[] volume = new double[count];
        Instant start = Instant.parse("2025-03-03T14:30:00Z");
        for (int i = 0; i < count; i++) {
            dates[i] = start.plusSeconds(900L * i);
            px[i] = 100 + i * 0.05 + Math.sin(i / 3.0);
            volume[i] = 1000;
        }
        return new BarSeries(symbol, dates, px, px, px, px, volume);
    }

    @Test
    void eachStrategyRunsOnItsOwnTickersOnly() {
        Map<String, TradingStrategy> known = new LinkedHashMap<>();
        known.put("kalman_trend", alternating("kalman_trend"));
        known.put("kama_trend", alternating("kama_trend"));
        when(strategies.getStrategies(any())).thenAnswer(i -> {
            Map<String, TradingStrategy> out = new LinkedHashMap<>();
            for (String name : i.<Collection<String>>getArgument(0)) {
                if (known.containsKey(name)) {
                    out.put(name, known.get(name));
                }
            }
            return out;
        });
        when(strategies.recommendedTimeframe(anyString())).thenReturn(Timeframe.M15);
        when(strategies.getParams(anyString())).thenReturn(Map.of());
        when(marketData.getBars(anyString(), any(), any())).thenAnswer(i -> bars(i.getArgument(0)));

        Map<String, List<String>> plan = new LinkedHashMap<>();
        plan.put("kalman_trend", List.of("aaoi", "mull"));
        plan.put("kama_trend", List.of("TQQQ"));
        BacktestRequest request = new BacktestRequest(
                null,
                null,
                LocalDate.of(2025, 3, 1),
                LocalDate.of(2025, 4, 1),
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                0.0,
                0.0,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null);

        List<LeaderboardEntryDto> board = service().runPlan(request, plan, new JobProgress(JobKind.PLAN));

        assertEquals(2, board.size());
        Map<String, List<String>> symbolsByStrategy = new LinkedHashMap<>();
        board.forEach(e -> symbolsByStrategy.put(e.strategy(), e.symbols()));
        assertEquals(List.of("AAOI", "MULL"), symbolsByStrategy.get("kalman_trend"));
        assertEquals(List.of("TQQQ"), symbolsByStrategy.get("kama_trend"));
        assertEquals(2, saved.size());
        verify(marketData, times(3)).getBars(anyString(), any(), any()); // each ticker loaded once
    }

    @Test
    void aPlanWithNoRowsIsRefused() {
        BacktestRequest request = new BacktestRequest(
                null,
                null,
                LocalDate.of(2025, 3, 1),
                LocalDate.of(2025, 4, 1),
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null);
        assertThrows(
                IllegalStateException.class, () -> service().runPlan(request, Map.of(), new JobProgress(JobKind.PLAN)));
        verifyNoInteractions(marketData);
    }
}
