package com.quant.finance.decision.data;

import java.time.Instant;

/**
 * Which channel each use reads: {@code backtestChannel} for backtests, the scanner and charts (cached in price_bar),
 * {@code liveChannel} for auto-trading's signal detection and prices.
 */
public record MarketDataSettings(
        MarketDataChannel backtestChannel, MarketDataChannel liveChannel, Instant updatedAt, String updatedBy) {

    static MarketDataSettings defaults() {
        return new MarketDataSettings(MarketDataChannel.ALPACA, MarketDataChannel.ALPACA, null, null);
    }
}
