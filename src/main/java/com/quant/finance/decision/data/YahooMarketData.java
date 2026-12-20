package com.quant.finance.decision.data;

import com.quant.finance.decision.config.ApplicationProperties;
import com.quant.finance.decision.entity.PriceBarEntity;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * Yahoo history for backtests, the scanner and charts, cached in price_bar as source "yahoo". It fetches the same
 * timeframe as the other channels ({@code application.alpaca.timeframe}); Yahoo keeps only about 30 days of 1Min bars
 * (see {@link YahooChart}), so intraday backtests on this channel are short.
 */
@Component
@Slf4j
@RequiredArgsConstructor
public class YahooMarketData implements MarketDataClient {

    private final YahooChart yahoo;
    private final ApplicationProperties properties;

    @Override
    public List<PriceBarEntity> fetchHistory(String symbol) {
        return fetchHistory(symbol, null);
    }

    @Override
    public List<PriceBarEntity> fetchHistory(String symbol, Instant since) {
        Instant end = Instant.now();
        Instant start = since != null
                ? since
                : end.minusSeconds(Math.round(properties.getDefaultHistoryYears() * 365.25 * 86400));
        String timeframe = configuredTimeframe();
        List<PriceBarEntity> out = yahoo.bars(symbol, timeframe, start, end).stream()
                .map(bar -> new PriceBarEntity(
                        symbol,
                        bar.time(),
                        bar.open(),
                        bar.high(),
                        bar.low(),
                        bar.close(),
                        bar.volume(),
                        YahooChart.SOURCE,
                        timeframe))
                .toList();
        log.info("Fetched {} {} bars for {} from Yahoo (since {})", out.size(), timeframe, symbol, start);
        return out;
    }

    @Override
    public String source() {
        return YahooChart.SOURCE;
    }

    @Override
    public String configuredTimeframe() {
        return properties.getAlpaca().getTimeframe();
    }
}
