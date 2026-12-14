package com.quant.finance.decision.autotrade;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.quant.finance.decision.client.ExecutionEngineClient;
import com.quant.finance.decision.client.ExecutionEngineClient.MarketBar;
import com.quant.finance.decision.client.ExecutionEngineClient.MarketBars;
import com.quant.finance.decision.client.ExecutionEngineClient.MarketPrices;
import com.quant.finance.decision.strategy.BarSeries;
import feign.FeignException;
import feign.Request;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class IbkrLiveDataTest {

    private ExecutionEngineClient api;
    private IbkrLiveData data;

    @BeforeEach
    void setUp() {
        api = mock(ExecutionEngineClient.class);
        data = new IbkrLiveData(api);
    }

    @Test
    void barsBecomeASeriesOldestFirst() {
        when(api.liveBars(eq("AAPL"), eq("1Min"), eq(3), any()))
                .thenReturn(new MarketBars(
                        "AAPL",
                        "1Min",
                        "ib",
                        List.of(
                                new MarketBar("2026-12-07T14:58:00Z", 1, 2, 0.5, 1.5, 100),
                                new MarketBar("2026-12-07T14:59:00Z", 1.5, 2.5, 1, 2, 200))));

        BarSeries series = data.bars("AAPL", LiveDataSource.Base.MIN1, 3);

        assertThat(series.date)
                .containsExactly(Instant.parse("2026-12-07T14:58:00Z"), Instant.parse("2026-12-07T14:59:00Z"));
        assertThat(series.close).containsExactly(1.5, 2);
        assertThat(series.volume).containsExactly(100, 200);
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

    @Test
    void executionEngineErrorsAreReadable() {
        Request request =
                Request.create(Request.HttpMethod.GET, "http://ee", Map.of(), null, StandardCharsets.UTF_8, null);
        when(api.liveBars(anyString(), anyString(), anyInt(), any()))
                .thenThrow(FeignException.errorStatus(
                        "liveBars",
                        feign.Response.builder()
                                .request(request)
                                .status(404)
                                .body(
                                        "{\"message\":\"IB error 200: No security definition has been found\"}",
                                        StandardCharsets.UTF_8)
                                .build()));

        assertThatThrownBy(() -> data.bars("NOPE", LiveDataSource.Base.DAY1, 30))
                .hasMessage("IBKR live bars for NOPE failed: ExecutionEngine answered 404: "
                        + "IB error 200: No security definition has been found");
    }
}
