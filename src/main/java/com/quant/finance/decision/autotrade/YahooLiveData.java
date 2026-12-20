package com.quant.finance.decision.autotrade;

import com.quant.finance.decision.data.YahooChart;
import com.quant.finance.decision.strategy.BarSeries;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * Yahoo market data for auto trading's signal detection: recent bars (in memory, topped up each check like Alpaca's)
 * and latest prices. Polled, not streamed. Yahoo keeps about 30 days of 1Min bars, so an intraday strategy asking for
 * a longer lookback gets those 30 days. Each top-up logs how old the newest 1Min bar is, to show how fresh Yahoo is.
 */
@Component
@Slf4j
@RequiredArgsConstructor
public class YahooLiveData implements LiveDataSource {

    private final YahooChart yahoo;
    private final Clock clock;
    private final Map<String, BarWindow> windows = new ConcurrentHashMap<>();

    @Override
    public BarSeries bars(String symbol, Base base, int lookbackDays) {
        BarWindow window = windows.computeIfAbsent(symbol + "|" + base, k -> new BarWindow());
        synchronized (window) {
            return window.update(
                    symbol,
                    Duration.ofDays(Math.max(1, lookbackDays)),
                    clock.instant(),
                    (from, to) -> fetch(symbol, base, from, to));
        }
    }

    private Map<Instant, BarWindow.Bar> fetch(String symbol, Base base, Instant from, Instant to) {
        Map<Instant, BarWindow.Bar> out = new LinkedHashMap<>();
        Instant newest = null;
        for (YahooChart.Bar bar : yahoo.bars(symbol, base.alpacaTimeframe, from, to)) {
            out.put(bar.time(), new BarWindow.Bar(bar.open(), bar.high(), bar.low(), bar.close(), bar.volume()));
            newest = bar.time();
        }
        if (base == Base.MIN1) {
            log.info(
                    "Yahoo live {} 1Min: {} bars from {}; newest starts {} ({})",
                    symbol,
                    out.size(),
                    from,
                    newest,
                    newest == null ? "none" : Duration.between(newest, to).toSeconds() + "s before now");
        }
        return out;
    }

    @Override
    public Map<String, Double> latestPrices(Collection<String> symbols) {
        Map<String, Double> out = new HashMap<>();
        for (String symbol : symbols) {
            try {
                double price = yahoo.price(symbol);
                if (price > 0) {
                    out.put(symbol, price);
                }
            } catch (RuntimeException e) {
                log.warn("Yahoo: no latest price for {}: {}", symbol, e.getMessage());
            }
        }
        return out;
    }
}
