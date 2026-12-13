package com.quant.finance.decision.data;

import com.quant.finance.decision.autotrade.ExecutionEngineClient;
import com.quant.finance.decision.autotrade.ExecutionEngineClient.MarketBar;
import com.quant.finance.decision.autotrade.ExecutionEngineClient.MarketBars;
import com.quant.finance.decision.config.ApplicationProperties;
import com.quant.finance.decision.entity.PriceBarEntity;
import feign.FeignException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * IBKR historical bars, fetched through ExecutionEngine (it holds the IB gateway connection). 1Min history is asked
 * for in windows of {@code application.execution-engine.intraday-days-per-call} days, the most ExecutionEngine
 * serves per call; IB only offers 1Min and 1Day here.
 */
@Component
@Slf4j
@RequiredArgsConstructor
public class IbkrMarketData implements MarketDataClient {

    public static final String SOURCE = "ib";

    private final ExecutionEngineClient executionEngine;
    private final ApplicationProperties properties;

    @Override
    public List<PriceBarEntity> fetchHistory(String symbol) {
        Instant end = Instant.now();
        return fetch(symbol, end.minusSeconds(Math.round(properties.getDefaultHistoryYears() * 365.25 * 86400)), end);
    }

    @Override
    public List<PriceBarEntity> fetchHistory(String symbol, Instant since) {
        Instant end = Instant.now();
        Instant start = since != null
                ? since
                : end.minusSeconds(Math.round(properties.getDefaultHistoryYears() * 365.25 * 86400));
        return fetch(symbol, start, end);
    }

    @Override
    public String source() {
        return SOURCE;
    }

    @Override
    public String configuredTimeframe() {
        return properties.getAlpaca().getTimeframe();
    }

    private List<PriceBarEntity> fetch(String symbol, Instant start, Instant end) {
        String timeframe = configuredTimeframe();
        Duration window =
                switch (timeframe) {
                    case "1Min" ->
                        Duration.ofDays(
                                Math.max(1, properties.getExecutionEngine().getIntradayDaysPerCall()));
                    case "1Day" -> Duration.between(start, end);
                    default ->
                        throw new IllegalStateException("IBKR data offers 1Min and 1Day bars, not '" + timeframe
                                + "' (application.alpaca.timeframe)");
                };
        // keyed by bar time: windows meet at their edges, and price_bar is unique per (symbol, source, bar_time)
        Map<Instant, PriceBarEntity> byTime = new LinkedHashMap<>();
        for (Instant from = start; from.isBefore(end); from = from.plus(window)) {
            Instant to = from.plus(window).isBefore(end) ? from.plus(window) : end;
            for (MarketBar bar : call(symbol, timeframe, from, to).bars()) {
                Instant time = Instant.parse(bar.time());
                byTime.put(
                        time,
                        new PriceBarEntity(
                                symbol,
                                time,
                                bar.open(),
                                bar.high(),
                                bar.low(),
                                bar.close(),
                                bar.volume(),
                                SOURCE,
                                timeframe));
            }
        }
        List<PriceBarEntity> out = new ArrayList<>(byTime.values());
        log.info(
                "Fetched {} {} bars for {} from IBKR via ExecutionEngine (since {})",
                out.size(),
                timeframe,
                symbol,
                start);
        return out;
    }

    private MarketBars call(String symbol, String timeframe, Instant from, Instant to) {
        try {
            return executionEngine.bars(
                    symbol, timeframe, from.toString(), to.toString(), ExecutionEngineClient.MARKET_DATA_TIMEOUTS);
        } catch (FeignException e) {
            throw new IllegalStateException(
                    "IBKR bars for " + symbol + " failed: " + ExecutionEngineClient.describe(e), e);
        }
    }
}
