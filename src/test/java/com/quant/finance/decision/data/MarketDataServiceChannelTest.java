package com.quant.finance.decision.data;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.quant.finance.decision.config.ApplicationProperties;
import com.quant.finance.decision.entity.PriceBarEntity;
import com.quant.finance.decision.repository.BarRow;
import com.quant.finance.decision.repository.PriceBarRepository;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Backtests read and fetch only the bars of the backtest channel. */
class MarketDataServiceChannelTest {

    private static final Instant T = Instant.parse("2026-12-07T15:00:00Z");

    private PriceBarRepository repo;
    private MarketDataSettingsService channels;
    private MarketDataClient ibkr;
    private MarketDataService service;

    @BeforeEach
    void setUp() {
        repo = mock(PriceBarRepository.class);
        channels = mock(MarketDataSettingsService.class);
        ibkr = mock(MarketDataClient.class);
        when(ibkr.source()).thenReturn("ib");
        when(ibkr.configuredTimeframe()).thenReturn("1Min");
        when(channels.backtestClient()).thenReturn(ibkr);
        service = new MarketDataService(repo, channels, new ApplicationProperties());
    }

    @Test
    void aSymbolNotCachedFromTheChannelIsFetchedFromIt() {
        when(repo.findTopBySymbolAndSourceOrderByBarTimeDesc("AAPL", "ib")).thenReturn(Optional.empty());
        List<PriceBarEntity> fetched = List.of(new PriceBarEntity("AAPL", T, 1, 2, 0.5, 1.5, 10, "ib", "1Min"));
        when(ibkr.fetchHistory("AAPL")).thenReturn(fetched);
        when(repo.findBarsBySymbol("AAPL", "ib")).thenReturn(List.of(new BarRow(T, 1, 2, 0.5, 1.5, 10)));

        assertThat(service.getBars("AAPL", null, null).close).containsExactly(1.5);
        verify(repo).saveAll(fetched);
    }

    @Test
    void cachedBarsOfTheChannelAreUsedWithoutFetching() {
        when(repo.findTopBySymbolAndSourceOrderByBarTimeDesc("AAPL", "ib"))
                .thenReturn(Optional.of(new PriceBarEntity("AAPL", T, 1, 2, 0.5, 1.5, 10, "ib", "1Min")));
        when(repo.findBarsBySymbol("AAPL", "ib")).thenReturn(List.of());

        service.getBars("AAPL", null, null);

        verify(ibkr, never()).fetchHistory(anyString());
    }

    @Test
    void refreshReplacesOnlyTheChannelsBars() {
        when(ibkr.fetchHistory("AAPL")).thenReturn(List.of());

        service.refresh("AAPL");

        verify(repo).deleteBySymbolAndSource("AAPL", "ib");
        verify(repo, never()).deleteBySymbol(anyString());
    }

    @Test
    void coverageAndSourceAreTheChannels() {
        when(repo.findSymbolCoverage("ib")).thenReturn(List.of());

        assertThat(service.coverage()).isEmpty();
        assertThat(service.activeSource()).isEqualTo("ib");
    }
}
