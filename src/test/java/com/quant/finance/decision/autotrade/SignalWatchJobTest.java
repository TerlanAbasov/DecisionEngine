package com.quant.finance.decision.autotrade;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.quant.finance.decision.autotrade.TradeCommand.Side;
import com.quant.finance.decision.config.ApplicationProperties;
import com.quant.finance.decision.engine.Timeframe;
import com.quant.finance.decision.event.Events.SignalFlipEvent;
import com.quant.finance.decision.telegram.SignalWatchEntity;
import com.quant.finance.decision.telegram.SignalWatchRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class SignalWatchJobTest {

    private static final Instant NOW = Instant.parse("2026-12-10T15:00:00Z");

    private final SignalScanner scanner = mock(SignalScanner.class);
    private final SignalWatchRepository repo = mock(SignalWatchRepository.class);
    private final List<Object> events = new ArrayList<>();
    private final SignalWatchJob job = new SignalWatchJob(
            scanner, repo, events::add, new ApplicationProperties(), Clock.fixed(NOW, ZoneOffset.UTC));

    private static SignalWatchEntity watch(String strategy, String symbol) {
        SignalWatchEntity watch = new SignalWatchEntity();
        watch.setStrategy(strategy);
        watch.setSymbol(symbol);
        return watch;
    }

    private static Flip flip(String strategy, String symbol, Instant barOpen) {
        return new Flip(strategy, symbol, Timeframe.values()[0], Side.BUY, barOpen, 1, 2, 0.5, 1.5);
    }

    @Test
    void publishesOnlyWatchedFlipsAndEachBarOnce() {
        when(repo.findAllByOrderByStrategyAscSymbolAsc())
                .thenReturn(List.of(watch("alpha", "AAPL"), watch("beta", null)));
        Instant bar = NOW.minusSeconds(120);
        when(scanner.scan(any(), any()))
                .thenReturn(new SignalScanner.Result(
                        List.of(flip("alpha", "AAPL", bar), flip("alpha", "MSFT", bar), flip("beta", "TSLA", bar)),
                        3,
                        0));

        assertThat(job.runOnce(NOW)).isEqualTo(2);
        assertThat(job.runOnce(NOW)).isZero(); // the same bars again
        assertThat(events).extracting(e -> ((SignalFlipEvent) e).symbol()).containsExactly("AAPL", "TSLA");
    }

    @Test
    void scansTheWatchedStrategiesOnTheirSymbolsOrTheUniverse() {
        when(repo.findAllByOrderByStrategyAscSymbolAsc())
                .thenReturn(List.of(watch("alpha", "AAPL"), watch("alpha", "MSFT")));
        when(scanner.scan(any(), any())).thenReturn(SignalScanner.Result.NONE);
        ArgumentCaptor<AutoTradeSettings> settings = ArgumentCaptor.forClass(AutoTradeSettings.class);

        job.runOnce(NOW);

        org.mockito.Mockito.verify(scanner).scan(settings.capture(), any());
        assertThat(settings.getValue().strategyNames()).containsExactly("alpha");
        assertThat(settings.getValue().symbols()).containsExactly("AAPL", "MSFT");
        assertThat(settings.getValue().enabledSince()).isEqualTo(NOW);
    }

    @Test
    void nothingWatchedMeansNoScan() {
        when(repo.findAllByOrderByStrategyAscSymbolAsc()).thenReturn(List.of());

        assertThat(job.runOnce(NOW)).isZero();
        org.mockito.Mockito.verifyNoInteractions(scanner);
    }
}
