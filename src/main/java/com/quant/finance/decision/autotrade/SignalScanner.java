package com.quant.finance.decision.autotrade;

import com.quant.finance.decision.autotrade.LiveDataSource.Base;
import com.quant.finance.decision.config.ExecutorConfig;
import com.quant.finance.decision.engine.Timeframe;
import com.quant.finance.decision.service.StrategyService;
import com.quant.finance.decision.service.UniverseService;
import com.quant.finance.decision.strategy.BarSeries;
import com.quant.finance.decision.strategy.TradingStrategy;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

/**
 * Looks at each symbol's bars in each strategy's own timeframe, but only when a new bar is due (see {@link CheckSchedule}), and reports the strategies
 * that changed their mind on the bar that just completed. Every strategy sees only completed bars, as in the backtests. While the strategy plan is in
 * use it decides which strategies run on which symbols; otherwise every listed strategy runs on every listed symbol.
 */
@Component
@Slf4j
class SignalScanner {

    /** Bars of history each strategy is evaluated on: enough for its indicators to warm up. */
    static final int LOOKBACK_BARS = 300;

    /** {@code checked}: (symbol, timeframe) pairs looked at; {@code errors}: pairs or strategies that could not be evaluated. */
    record Result(List<Flip> flips, int checked, int errors) {
        static final Result NONE = new Result(List.of(), 0, 0);

        static Result merge(List<Result> parts) {
            List<Flip> flips = new ArrayList<>();
            int checked = 0;
            int errors = 0;
            for (Result part : parts) {
                flips.addAll(part.flips());
                checked += part.checked();
                errors += part.errors();
            }
            return new Result(flips, checked, errors);
        }
    }

    private final StrategyService strategies;
    private final UniverseService universe;
    private final LiveDataSource data;
    private final Executor executor;
    /** Strategies and symbols to skip; null for watches, which report every flip. */
    private final AutoTradePauses pauses;
    /** The strategy plan; null for watches, which use the settings' lists. */
    private final StrategyPlanService plan;

    private final CheckSchedule schedule = new CheckSchedule();

    @Autowired
    SignalScanner(
            StrategyService strategies,
            UniverseService universe,
            LiveDataSource data,
            @Qualifier(ExecutorConfig.BACKTEST_EXECUTOR) Executor executor,
            AutoTradePauses pauses,
            StrategyPlanService plan) {
        this.strategies = strategies;
        this.universe = universe;
        this.data = data;
        this.executor = executor;
        this.pauses = pauses;
        this.plan = plan;
    }

    /** A scanner without the strategy plan (watches, tests): the settings' lists decide. */
    SignalScanner(
            StrategyService strategies,
            UniverseService universe,
            LiveDataSource data,
            Executor executor,
            AutoTradePauses pauses) {
        this(strategies, universe, data, executor, pauses, null);
    }

    Result scan(AutoTradeSettings settings, Instant now) {
        Map<String, Map<Timeframe, List<TradingStrategy>>> work = new LinkedHashMap<>();
        Map<String, Map<String, Double>> params = new HashMap<>();
        Map<String, Timeframe> frames = new HashMap<>(); // looked up once per strategy, not per symbol
        for (Map.Entry<String, List<TradingStrategy>> entry :
                strategiesBySymbol(settings).entrySet()) {
            if (pauses != null && pauses.symbolPaused(entry.getKey())) {
                continue;
            }
            Map<Timeframe, List<TradingStrategy>> byFrame = new EnumMap<>(Timeframe.class);
            for (TradingStrategy strategy : entry.getValue()) {
                if (pauses != null && pauses.strategyPaused(strategy.name())) {
                    continue;
                }
                Timeframe frame = frames.computeIfAbsent(
                        strategy.name(), name -> SignalEvaluator.liveFrame(strategies.recommendedTimeframe(name)));
                byFrame.computeIfAbsent(frame, f -> new ArrayList<>()).add(strategy);
                params.computeIfAbsent(strategy.name(), strategies::getParams);
            }
            if (!byFrame.isEmpty()) {
                work.put(entry.getKey(), byFrame);
            }
        }

        if (work.isEmpty()) {
            return Result.NONE;
        }

        List<CompletableFuture<Result>> perSymbol = new ArrayList<>();
        work.forEach((symbol, byFrame) -> perSymbol.add(CompletableFuture.supplyAsync(
                () -> scanSymbol(symbol, byFrame, params, settings.enabledSince(), now), executor)));

        List<Result> results = new ArrayList<>();
        for (CompletableFuture<Result> future : perSymbol) {
            try {
                results.add(future.join());
            } catch (CompletionException e) {
                log.error("Auto-trading: a symbol could not be scanned", e.getCause());
                results.add(new Result(List.of(), 0, 1));
            }
        }
        return Result.merge(results);
    }

    /** Symbol to the strategies to run on it: the plan's pairs while it is in use, else every listed strategy on every listed symbol. */
    private Map<String, List<TradingStrategy>> strategiesBySymbol(AutoTradeSettings settings) {
        StrategyPlan current = plan == null ? StrategyPlan.EMPTY : plan.current();
        Map<String, List<TradingStrategy>> out = new LinkedHashMap<>();
        if (current.inUse()) {
            Map<String, TradingStrategy> known =
                    strategies.getStrategies(current.symbolsByStrategy().keySet());
            current.strategiesBySymbol()
                    .forEach((symbol, names) -> out.put(
                            symbol,
                            names.stream()
                                    .filter(known::containsKey)
                                    .map(known::get)
                                    .toList()));
            return out;
        }
        List<TradingStrategy> listed =
                List.copyOf(settings.strategiesIn(strategies).values());
        for (String symbol : settings.symbolsIn(universe)) {
            out.put(symbol, listed);
        }
        return out;
    }

    private Result scanSymbol(
            String symbol,
            Map<Timeframe, List<TradingStrategy>> byFrame,
            Map<String, Map<String, Double>> params,
            Instant enabledSince,
            Instant now) {
        List<Timeframe> due = byFrame.keySet().stream()
                .filter(frame ->
                        schedule.isDue(symbol, frame, now, data.dataThrough(symbol, SignalEvaluator.baseFor(frame))))
                .toList();
        if (due.isEmpty()) {
            return Result.NONE;
        }

        Map<Base, BarSeries> bars = fetchBars(symbol, due);
        List<Flip> flips = new ArrayList<>();
        int errors = 0;
        for (Timeframe frame : due) {
            BarSeries base = bars.get(SignalEvaluator.baseFor(frame));
            if (base == null) {
                errors++;
                schedule.checked(symbol, frame, null, now);
                continue;
            }
            Instant lastBar = null;
            for (TradingStrategy strategy : byFrame.get(frame)) {
                try {
                    SignalEvaluator.Reading reading =
                            SignalEvaluator.read(strategy, params.get(strategy.name()), base, frame, now);
                    if (reading == null) {
                        continue; // not enough history yet
                    }
                    lastBar = reading.barOpen();
                    Flip.detect(strategy.name(), symbol, frame, reading, enabledSince, now)
                            .ifPresent(flips::add);
                } catch (RuntimeException e) {
                    errors++;
                    log.warn("Auto-trading: {} on {} {} failed: {}", strategy.name(), symbol, frame, e.toString());
                }
            }
            schedule.checked(symbol, frame, lastBar, now);
        }
        return new Result(flips, due.size(), errors);
    }

    /** One fetch per base granularity, covering the longest lookback any due timeframe needs; a base that could not be fetched is missing. */
    private Map<Base, BarSeries> fetchBars(String symbol, List<Timeframe> due) {
        Map<Base, Integer> lookbackDays = new EnumMap<>(Base.class);
        for (Timeframe frame : due) {
            lookbackDays.merge(
                    SignalEvaluator.baseFor(frame), SignalEvaluator.lookbackDays(frame, LOOKBACK_BARS), Math::max);
        }

        Map<Base, BarSeries> bars = new EnumMap<>(Base.class);
        lookbackDays.forEach((base, days) -> {
            try {
                bars.put(base, data.bars(symbol, base, days));
            } catch (RuntimeException e) {
                log.warn("Auto-trading: no {} bars for {}: {}", base, symbol, e.getMessage());
            }
        });
        return bars;
    }
}
