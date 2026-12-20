package com.quant.finance.decision.autotrade;

import com.quant.finance.decision.data.MarketDataChannel;
import com.quant.finance.decision.data.MarketDataSettingsService;
import com.quant.finance.decision.strategy.BarSeries;
import java.time.Instant;
import java.util.Collection;
import java.util.Map;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

/** The live data auto-trading uses: each call goes to the live channel chosen in the market-data settings. */
@Component
@Primary
public class RoutingLiveData implements LiveDataSource {

    private final MarketDataSettingsService settings;
    private final AlpacaLiveData alpaca;
    private final IbkrLiveData ibkr;
    private final YahooLiveData yahoo;

    public RoutingLiveData(
            MarketDataSettingsService settings, AlpacaLiveData alpaca, IbkrLiveData ibkr, YahooLiveData yahoo) {
        this.settings = settings;
        this.alpaca = alpaca;
        this.ibkr = ibkr;
        this.yahoo = yahoo;
    }

    @Override
    public BarSeries bars(String symbol, Base base, int lookbackDays) {
        return active().bars(symbol, base, lookbackDays);
    }

    @Override
    public Instant dataThrough(String symbol, Base base) {
        return active().dataThrough(symbol, base);
    }

    @Override
    public Map<String, Double> latestPrices(Collection<String> symbols) {
        return active().latestPrices(symbols);
    }

    private LiveDataSource active() {
        MarketDataChannel channel = settings.current().liveChannel();
        return switch (channel) {
            case IBKR -> ibkr;
            case YAHOO -> yahoo;
            case ALPACA -> alpaca;
        };
    }
}
