package com.quant.finance.decision.autotrade;

import com.quant.finance.decision.autotrade.LiveDataSource.Base;
import com.quant.finance.decision.data.IbkrMarketData;
import com.quant.finance.decision.entity.PriceBarEntity;
import com.quant.finance.decision.repository.BarRow;
import com.quant.finance.decision.repository.PriceBarRepository;
import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * IBKR live bars in price_bar (source "ib"), next to the history the backtests cached. A symbol's cache holds one
 * timeframe (application.alpaca.timeframe), so live bars are read from it and added to it only at that timeframe, and
 * only to a symbol that is already cached: a cache this started would look complete to the backtests while holding
 * days, not years.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LiveBarStore {

    private final PriceBarRepository repo;

    /**
     * What price_bar holds for a symbol at a base.
     *
     * @param bars the cached bars in the range asked for, by time
     * @param newest the symbol's newest cached bar overall, or null when it is not cached at this base (then nothing
     *     is read from or added to the cache)
     */
    record Cached(Map<Instant, BarWindow.Bar> bars, Instant newest) {
        static final Cached NONE = new Cached(Map.of(), null);
    }

    /** The symbol's cached bars with {@code from <= time <= to}, when its cache is kept at {@code base}. */
    @Transactional(readOnly = true)
    public Cached load(String symbol, Base base, Instant from, Instant to) {
        PriceBarEntity newest = repo.findTopBySymbolAndSourceOrderByBarTimeDesc(symbol, IbkrMarketData.SOURCE)
                .orElse(null);
        if (newest == null || !base.alpacaTimeframe.equalsIgnoreCase(newest.getTimeframe())) {
            return Cached.NONE;
        }
        Map<Instant, BarWindow.Bar> bars = new LinkedHashMap<>();
        for (BarRow row : repo.findBarsBySymbolBetween(symbol, IbkrMarketData.SOURCE, from, to)) {
            bars.put(row.barTime(), new BarWindow.Bar(row.open(), row.high(), row.low(), row.close(), row.volume()));
        }
        return new Cached(bars, newest.getBarTime());
    }

    /** Adds the bars, or updates the rows already there for their times. */
    @Transactional
    public void save(String symbol, Base base, Map<Instant, BarWindow.Bar> bars) {
        if (bars.isEmpty()) {
            return;
        }
        Map<Instant, PriceBarEntity> existing = new HashMap<>();
        for (PriceBarEntity row :
                repo.findBySymbolAndSourceAndBarTimeIn(symbol, IbkrMarketData.SOURCE, bars.keySet())) {
            existing.put(row.getBarTime(), row);
        }
        List<PriceBarEntity> rows = bars.entrySet().stream()
                .map(entry -> {
                    BarWindow.Bar bar = entry.getValue();
                    PriceBarEntity row = existing.get(entry.getKey());
                    if (row == null) {
                        return new PriceBarEntity(
                                symbol,
                                entry.getKey(),
                                bar.open(),
                                bar.high(),
                                bar.low(),
                                bar.close(),
                                bar.volume(),
                                IbkrMarketData.SOURCE,
                                base.alpacaTimeframe);
                    }
                    row.setOpen(bar.open());
                    row.setHigh(bar.high());
                    row.setLow(bar.low());
                    row.setClose(bar.close());
                    row.setVolume(bar.volume());
                    return row;
                })
                .toList();
        repo.saveAll(rows);
        log.debug(
                "Live bars: stored {} {} bar(s) of {} ({} new)",
                rows.size(),
                base,
                symbol,
                rows.size() - existing.size());
    }
}
