package com.quant.finance.decision.autotrade;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.quant.finance.decision.client.ExecutionEngineClient;
import com.quant.finance.decision.client.ExecutionEngineClient.MarketPrices;
import com.quant.finance.decision.strategy.BarSeries;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class IbkrLiveDataTest {

    private ExecutionEngineClient api;
    private IbkrLiveFeed feed;
    private IbkrLiveData data;

    @BeforeEach
    void setUp() {
        api = mock(ExecutionEngineClient.class);
        feed = mock(IbkrLiveFeed.class);
        data = new IbkrLiveData(api, feed);
    }

    @Test
    void barsAndTheirCompletenessComeFromTheFeed() {
        BarSeries series = new BarSeries(
                "AAPL", new Instant[0], new double[0], new double[0], new double[0], new double[0], new double[0]);
        Instant through = Instant.parse("2026-12-07T15:00:00Z");
        when(feed.bars("AAPL", LiveDataSource.Base.MIN1, 3)).thenReturn(series);
        when(feed.dataThrough("AAPL", LiveDataSource.Base.MIN1)).thenReturn(through);

        assertThat(data.bars("AAPL", LiveDataSource.Base.MIN1, 3)).isSameAs(series);
        assertThat(data.dataThrough("AAPL", LiveDataSource.Base.MIN1)).isEqualTo(through);
    }

    @Test
    void pricesAreAskedForInOneCall() {
        when(api.prices(eq("AAPL,MSFT"), any())).thenReturn(new MarketPrices("ib", Map.of("AAPL", 201.5)));

        assertThat(data.latestPrices(List.of("AAPL", "MSFT"))).containsExactly(Map.entry("AAPL", 201.5));
    }

    @Test
    void noSymbolsNoCall() {
        assertThat(data.latestPrices(List.of())).isEmpty();
        verifyNoInteractions(api);
    }
}
