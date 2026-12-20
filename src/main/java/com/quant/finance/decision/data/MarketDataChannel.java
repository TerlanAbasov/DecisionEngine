package com.quant.finance.decision.data;

import java.util.Locale;

/** Where market data comes from. {@code source} is what price_bar.source and {@link MarketDataClient#source()} say. */
public enum MarketDataChannel {
    ALPACA("alpaca"),
    IBKR("ib"),
    YAHOO("yahoo");

    public final String source;

    MarketDataChannel(String source) {
        this.source = source;
    }

    public static MarketDataChannel from(String value) {
        if (value != null) {
            String wanted = value.trim().toUpperCase(Locale.ROOT);
            for (MarketDataChannel channel : values()) {
                if (channel.name().equals(wanted)) {
                    return channel;
                }
            }
        }
        throw new IllegalArgumentException("Market data channel must be ALPACA, IBKR or YAHOO, not " + value);
    }
}
