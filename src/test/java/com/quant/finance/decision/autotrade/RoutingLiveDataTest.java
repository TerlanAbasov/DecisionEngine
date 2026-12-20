package com.quant.finance.decision.autotrade;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.quant.finance.decision.data.MarketDataChannel;
import com.quant.finance.decision.data.MarketDataSettings;
import com.quant.finance.decision.data.MarketDataSettingsService;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class RoutingLiveDataTest {

    private final MarketDataSettingsService settings = mock(MarketDataSettingsService.class);
    private final AlpacaLiveData alpaca = mock(AlpacaLiveData.class);
    private final IbkrLiveData ibkr = mock(IbkrLiveData.class);
    private final YahooLiveData yahoo = mock(YahooLiveData.class);
    private final RoutingLiveData routing = new RoutingLiveData(settings, alpaca, ibkr, yahoo);

    private void liveChannel(MarketDataChannel channel) {
        when(settings.current()).thenReturn(new MarketDataSettings(MarketDataChannel.ALPACA, channel, null, null));
    }

    @Test
    void ibkrLiveChannelReadsIbkr() {
        liveChannel(MarketDataChannel.IBKR);
        when(ibkr.latestPrices(List.of("AAPL"))).thenReturn(Map.of("AAPL", 201.5));

        assertThat(routing.latestPrices(List.of("AAPL"))).containsEntry("AAPL", 201.5);
        verifyNoInteractions(alpaca);
    }

    @Test
    void alpacaLiveChannelReadsAlpacaEvenWhenBacktestsUseIbkr() {
        when(settings.current())
                .thenReturn(new MarketDataSettings(MarketDataChannel.IBKR, MarketDataChannel.ALPACA, null, null));
        when(alpaca.latestPrices(List.of("AAPL"))).thenReturn(Map.of("AAPL", 200.0));

        assertThat(routing.latestPrices(List.of("AAPL"))).containsEntry("AAPL", 200.0);
        verifyNoInteractions(ibkr);
    }

    @Test
    void yahooLiveChannelReadsYahoo() {
        liveChannel(MarketDataChannel.YAHOO);
        when(yahoo.latestPrices(List.of("AAPL"))).thenReturn(Map.of("AAPL", 199.0));

        assertThat(routing.latestPrices(List.of("AAPL"))).containsEntry("AAPL", 199.0);
        verifyNoInteractions(alpaca, ibkr);
    }
}
