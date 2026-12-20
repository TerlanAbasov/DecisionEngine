package com.quant.finance.decision.data;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.quant.finance.decision.client.ExecutionEngineClient;
import feign.FeignException;
import feign.Request;
import feign.RetryableException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class MarketDataSettingsServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-13T10:00:00Z");

    private MarketDataSettingsRepository repo;
    private MarketDataClient alpaca;
    private MarketDataClient ibkr;
    private ExecutionEngineClient executionEngine;
    private MarketDataSettingsService service;

    @BeforeEach
    void setUp() {
        repo = mock(MarketDataSettingsRepository.class);
        alpaca = mock(MarketDataClient.class);
        when(alpaca.source()).thenReturn("alpaca");
        ibkr = mock(MarketDataClient.class);
        when(ibkr.source()).thenReturn("ib");
        executionEngine = mock(ExecutionEngineClient.class);
        service = new MarketDataSettingsService(
                repo, List.of(alpaca, ibkr), Clock.fixed(NOW, ZoneOffset.UTC), executionEngine);
    }

    @Test
    void withoutARowBothChannelsAreAlpacaAndTheRowIsCreated() {
        when(repo.findById(1L)).thenReturn(Optional.empty());

        MarketDataSettings settings = service.current();

        assertThat(settings.backtestChannel()).isEqualTo(MarketDataChannel.ALPACA);
        assertThat(settings.liveChannel()).isEqualTo(MarketDataChannel.ALPACA);
        assertThat(service.backtestClient()).isSameAs(alpaca);
        verify(repo).save(any());
    }

    @Test
    void anUpdateIsSavedAndUsedFromTheNextRead() {
        when(repo.findById(1L)).thenReturn(Optional.empty());

        service.update(MarketDataChannel.IBKR, MarketDataChannel.ALPACA);

        ArgumentCaptor<MarketDataSettingsEntity> saved = ArgumentCaptor.forClass(MarketDataSettingsEntity.class);
        verify(repo, times(2)).save(saved.capture()); // the defaults, then the update
        assertThat(saved.getValue().getBacktestChannel()).isEqualTo(MarketDataChannel.IBKR);
        assertThat(saved.getValue().getLiveChannel()).isEqualTo(MarketDataChannel.ALPACA);
        assertThat(saved.getValue().getUpdatedAt()).isEqualTo(NOW);
        assertThat(service.backtestClient()).isSameAs(ibkr);
        assertThat(service.current().liveChannel()).isEqualTo(MarketDataChannel.ALPACA);
    }

    @Test
    void bothChannelsAreRequired() {
        assertThatThrownBy(() -> service.update(MarketDataChannel.IBKR, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void channelNamesAreCheckedCaseInsensitively() {
        assertThat(MarketDataChannel.from("ibkr")).isEqualTo(MarketDataChannel.IBKR);
        assertThat(MarketDataChannel.from(" Yahoo ")).isEqualTo(MarketDataChannel.YAHOO);
        assertThatThrownBy(() -> MarketDataChannel.from("google")).hasMessageContaining("ALPACA, IBKR or YAHOO");
    }

    @Test
    void ibkrStatusReportsTheGatewayConnection() {
        when(executionEngine.engineStatus(any()))
                .thenReturn(new ExecutionEngineClient.EngineStatus(true, "127.0.0.1", 4002, false))
                .thenReturn(new ExecutionEngineClient.EngineStatus(false, "127.0.0.1", 4002, false));

        assertThat(service.ibkrStatus()).isEqualTo(new IbkrStatus(true, true, null));
        assertThat(service.ibkrStatus())
                .isEqualTo(new IbkrStatus(true, false, "ExecutionEngine is not connected to the IB gateway"));
    }

    @Test
    void ibkrStatusReportsAnUnreachableExecutionEngine() {
        Request request =
                Request.create(Request.HttpMethod.GET, "http://ee", Map.of(), null, StandardCharsets.UTF_8, null);
        when(executionEngine.engineStatus(any()))
                .thenThrow(
                        new RetryableException(-1, "Connection refused", Request.HttpMethod.GET, (Long) null, request));

        IbkrStatus status = service.ibkrStatus();

        assertThat(status.executionEngineReachable()).isFalse();
        assertThat(status.message()).startsWith("ExecutionEngine unreachable");
    }

    @Test
    void ibkrStatusReportsAnEngineError() {
        Request request =
                Request.create(Request.HttpMethod.GET, "http://ee", Map.of(), null, StandardCharsets.UTF_8, null);
        when(executionEngine.engineStatus(any()))
                .thenThrow(FeignException.errorStatus(
                        "engineStatus",
                        feign.Response.builder()
                                .request(request)
                                .status(401)
                                .body("{\"message\":\"bad token\"}", StandardCharsets.UTF_8)
                                .build()));

        assertThat(service.ibkrStatus().message()).isEqualTo("ExecutionEngine answered 401: bad token");
    }
}
