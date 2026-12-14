package com.quant.finance.decision.autotrade;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.quant.finance.decision.client.ExecutionEngineClient;
import com.quant.finance.decision.telegram.MutableClock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class LiveRepairsTest {

    private final IbkrLiveFeed feed = mock(IbkrLiveFeed.class);
    private final ExecutionEngineClient executionEngine = mock(ExecutionEngineClient.class);
    private final List<LiveIncident> events = new ArrayList<>();
    private final LiveRepairs repairs = new LiveRepairs(
            feed, executionEngine, event -> events.add((LiveIncident) event), new MutableClock(Instant.EPOCH));

    @Test
    void aResubscribeRestartsEveryStreamOfTheSymbolAndRefillsItsWindows() {
        when(feed.streamedTimeframes("AAPL")).thenReturn(List.of("1Min"));
        when(executionEngine.restartStream("1Min", "AAPL"))
                .thenReturn(Map.of("message", "Restarting the IB stream of AAPL at 1Min."));

        assertThat(repairs.resubscribe("aapl", "admin")).isEqualTo("Restarting the IB stream of AAPL at 1Min.");

        verify(feed).forceTopUp("AAPL");
        assertThat(events).extracting(LiveIncident::kind).containsExactly(LiveIncident.Kind.REPAIR);
        assertThat(events.get(0).detail()).startsWith("Resubscribe by admin");
    }

    @Test
    void nothingIsDoneForASymbolNobodyReadsFromIbkr() {
        when(feed.streamedTimeframes("MSFT")).thenReturn(List.of());

        assertThatThrownBy(() -> repairs.resubscribe("MSFT", "admin")).hasMessageContaining("not streamed");
        assertThatThrownBy(() -> repairs.topUp("MSFT", "admin")).hasMessageContaining("nothing to top up");
        assertThatThrownBy(() -> repairs.topUp("$$", "admin")).hasMessage("Invalid symbol: $$");
        verify(executionEngine, never()).restartStream("1Min", "MSFT");
        assertThat(events).isEmpty();
    }
}
