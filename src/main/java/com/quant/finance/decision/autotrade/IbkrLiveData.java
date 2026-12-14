package com.quant.finance.decision.autotrade;

import com.quant.finance.decision.client.ExecutionEngineClient;
import com.quant.finance.decision.client.ExecutionEngineClient.MarketBar;
import com.quant.finance.decision.client.ExecutionEngineClient.MarketBars;
import com.quant.finance.decision.strategy.BarSeries;
import feign.FeignException;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * IBKR market data for auto trading's signal detection, through ExecutionEngine: it keeps an IB stream open per
 * symbol and answers from memory, so polling every tick costs no IB requests.
 */
@Component
@RequiredArgsConstructor
public class IbkrLiveData implements LiveDataSource {

    private final ExecutionEngineClient executionEngine;

    @Override
    public BarSeries bars(String symbol, Base base, int lookbackDays) {
        MarketBars response;
        try {
            response = executionEngine.liveBars(
                    symbol,
                    base.alpacaTimeframe,
                    Math.max(1, lookbackDays),
                    ExecutionEngineClient.MARKET_DATA_TIMEOUTS);
        } catch (FeignException e) {
            throw new IllegalStateException(
                    "IBKR live bars for " + symbol + " failed: " + ExecutionEngineClient.describe(e), e);
        }
        return toSeries(symbol, response.bars() == null ? List.of() : response.bars());
    }

    @Override
    public Map<String, Double> latestPrices(Collection<String> symbols) {
        if (symbols.isEmpty()) {
            return new HashMap<>();
        }
        try {
            Map<String, Double> prices = executionEngine
                    .prices(String.join(",", symbols), ExecutionEngineClient.MARKET_DATA_TIMEOUTS)
                    .prices();
            return prices == null ? new HashMap<>() : new HashMap<>(prices);
        } catch (FeignException e) {
            throw new IllegalStateException("IBKR prices failed: " + ExecutionEngineClient.describe(e), e);
        }
    }

    static BarSeries toSeries(String symbol, List<MarketBar> bars) {
        int count = bars.size();
        Instant[] date = new Instant[count];
        double[] open = new double[count];
        double[] high = new double[count];
        double[] low = new double[count];
        double[] close = new double[count];
        double[] volume = new double[count];
        for (int i = 0; i < count; i++) {
            MarketBar bar = bars.get(i);
            date[i] = Instant.parse(bar.time());
            open[i] = bar.open();
            high[i] = bar.high();
            low[i] = bar.low();
            close[i] = bar.close();
            volume[i] = bar.volume();
        }
        return new BarSeries(symbol, date, open, high, low, close, volume);
    }
}
