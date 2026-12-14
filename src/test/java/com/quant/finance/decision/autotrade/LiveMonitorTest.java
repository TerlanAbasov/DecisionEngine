package com.quant.finance.decision.autotrade;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.quant.finance.decision.autotrade.AutoTradeSettings.OrderType;
import com.quant.finance.decision.autotrade.AutoTradeSettings.TimeInForce;
import com.quant.finance.decision.data.MarketDataChannel;
import com.quant.finance.decision.data.MarketDataSettings;
import com.quant.finance.decision.data.MarketDataSettingsService;
import com.quant.finance.decision.telegram.MutableClock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class LiveMonitorTest {

    private static final Instant NOW = Instant.parse("2026-12-07T15:00:30Z");

    private final MutableClock clock = new MutableClock(NOW);
    private final IbkrLiveFeed feed = mock(IbkrLiveFeed.class);
    private final AutoTradeConfigService config = mock(AutoTradeConfigService.class);
    private final AutoTradeCommandRepository commands = mock(AutoTradeCommandRepository.class);
    private final MarketDataSettingsService marketData = mock(MarketDataSettingsService.class);
    private final List<LiveIncident> raised = new ArrayList<>();
    private final List<AutoTradeCommandEntity> recent = new ArrayList<>();
    private LiveMonitor monitor;

    @BeforeEach
    void setUp() {
        when(config.current())
                .thenReturn(
                        new AutoTradeSettings(true, NOW, 1, OrderType.MKT, TimeInForce.DAY, List.of(), List.of(), 25));
        when(marketData.current())
                .thenReturn(new MarketDataSettings(MarketDataChannel.ALPACA, MarketDataChannel.IBKR, null, null));
        when(commands.findByCreatedAtGreaterThanEqual(any())).thenAnswer(i -> recent);
        monitor = new LiveMonitor(
                feed,
                config,
                commands,
                marketData,
                mock(LiveEventLog.class),
                event -> raised.add((LiveIncident) event),
                clock);
    }

    private static IbkrLiveFeed.WindowStatus window(String symbol, boolean behind) {
        return new IbkrLiveFeed.WindowStatus(symbol, "MIN1", 100, NOW, NOW, false, behind, NOW, NOW);
    }

    private void feed(boolean streaming, IbkrLiveFeed.WindowStatus... windows) {
        when(feed.status())
                .thenReturn(new IbkrLiveFeed.FeedStatus(
                        true, streaming, NOW, "b:1", null, streaming ? null : clock.instant(), List.of(windows)));
    }

    private List<LiveIncident.Kind> kinds() {
        return raised.stream().map(LiveIncident::kind).toList();
    }

    private static AutoTradeCommandEntity command(String status, Instant barOpen, Instant sentAt) {
        AutoTradeCommandEntity row = new AutoTradeCommandEntity();
        row.setStatus(status);
        row.setTimeframe("M15");
        row.setBarOpen(barOpen);
        row.setCreatedAt(sentAt);
        row.setSymbol("AAPL");
        return row;
    }

    @Test
    void aStreamDownForTwoMinutesIsRaisedOnceAndItsReturnOnce() {
        feed(false, window("AAPL", false));
        monitor.check();
        clock.advance(Duration.ofSeconds(90));
        monitor.check();
        assertThat(kinds()).isEmpty();

        clock.advance(Duration.ofSeconds(31));
        monitor.check();
        monitor.check();
        assertThat(kinds()).containsExactly(LiveIncident.Kind.STREAM_DOWN);

        feed(true, window("AAPL", false));
        monitor.check();
        monitor.check();
        assertThat(kinds()).containsExactly(LiveIncident.Kind.STREAM_DOWN, LiveIncident.Kind.STREAM_UP);
    }

    @Test
    void aDownStreamDoesNotMatterWhileLiveTradingReadsAlpaca() {
        when(marketData.current())
                .thenReturn(new MarketDataSettings(MarketDataChannel.ALPACA, MarketDataChannel.ALPACA, null, null));
        feed(false, window("AAPL", false));
        monitor.check();
        clock.advance(Duration.ofMinutes(5));
        monitor.check();

        assertThat(kinds()).isEmpty();
    }

    @Test
    void aSymbolFallingBehindIsRaisedWhenItStartsNotOnEveryCheck() {
        feed(true, window("AAPL", true), window("MSFT", false));
        monitor.check();
        monitor.check();
        feed(true, window("AAPL", true), window("MSFT", true));
        monitor.check();

        assertThat(raised).extracting(LiveIncident::symbol).containsExactly("AAPL", "MSFT");
    }

    @Test
    void slowSignalsAndFailingCommandsAreRaisedOnceWhileTheyLast() {
        feed(true);
        Instant bar = NOW.minus(Duration.ofMinutes(15)).minusSeconds(30); // closed 30 s ago
        for (int i = 0; i < 3; i++) {
            recent.add(command("SENT", bar, NOW.minusSeconds(10))); // 20 s after the close
            recent.add(command("REJECTED", bar, NOW.minusSeconds(5)));
        }

        monitor.check();
        monitor.check();

        assertThat(kinds()).containsExactly(LiveIncident.Kind.SLOW_SIGNALS, LiveIncident.Kind.COMMANDS_FAILING);
        assertThat(raised.get(0).detail()).contains("20.0 s");
    }
}
