package com.quant.finance.decision.autotrade;

import com.quant.finance.decision.client.ExecutionEngineClient;
import com.quant.finance.decision.strategy.BarSeries;
import feign.FeignException;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * IBKR market data for auto trading's signal detection: bars from {@link IbkrLiveFeed} (windows kept here, filled by
 * ExecutionEngine's stream of closed bars) and latest prices from ExecutionEngine (a live stream's last price, else an
 * IB snapshot).
 */
@Component
@RequiredArgsConstructor
public class IbkrLiveData implements LiveDataSource {

    private final ExecutionEngineClient executionEngine;
    private final IbkrLiveFeed feed;

    @Override
    public BarSeries bars(String symbol, Base base, int lookbackDays) {
        return feed.bars(symbol, base, lookbackDays);
    }

    @Override
    public Instant dataThrough(String symbol, Base base) {
        return feed.dataThrough(symbol, base);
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
}
