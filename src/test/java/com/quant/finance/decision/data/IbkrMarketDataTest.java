package com.quant.finance.decision.data;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.quant.finance.decision.autotrade.ExecutionEngineClient;
import com.quant.finance.decision.autotrade.ExecutionEngineClient.MarketBar;
import com.quant.finance.decision.autotrade.ExecutionEngineClient.MarketBars;
import com.quant.finance.decision.config.ApplicationProperties;
import com.quant.finance.decision.entity.PriceBarEntity;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class IbkrMarketDataTest {

    private ExecutionEngineClient api;
    private ApplicationProperties properties;
    private IbkrMarketData data;
    private final List<String[]> windows = new ArrayList<>();

    @BeforeEach
    void setUp() {
        api = mock(ExecutionEngineClient.class);
        properties = new ApplicationProperties();
        properties.getAlpaca().setTimeframe("1Min");
        data = new IbkrMarketData(api, properties);
        when(api.bars(anyString(), anyString(), anyString(), anyString(), any()))
                .thenAnswer(inv -> {
                    String from = inv.getArgument(2);
                    windows.add(new String[] {from, inv.getArgument(3)});
                    // one bar at the window's start, and the same bar again from the next window's edge
                    return new MarketBars("AAPL", "1Min", "ib", List.of(new MarketBar(from, 1, 2, 0.5, 1.5, 10)));
                });
    }

    @Test
    void minuteHistoryIsAskedForInTenDayWindows() {
        Instant since = Instant.now().minus(Duration.ofDays(25));

        List<PriceBarEntity> bars = data.fetchHistory("AAPL", since);

        assertThat(windows).hasSize(3);
        assertThat(windows.get(0)[0]).isEqualTo(since.toString());
        assertThat(windows.get(1)[0]).isEqualTo(since.plus(Duration.ofDays(10)).toString());
        assertThat(Instant.parse(windows.get(2)[1])).isAfter(since.plus(Duration.ofDays(20)));
        assertThat(bars).hasSize(3).allSatisfy(bar -> {
            assertThat(bar.getSource()).isEqualTo("ib");
            assertThat(bar.getTimeframe()).isEqualTo("1Min");
        });
    }

    @Test
    void dailyHistoryIsOneCall() {
        properties.getAlpaca().setTimeframe("1Day");

        data.fetchHistory("AAPL", Instant.now().minus(Duration.ofDays(800)));

        assertThat(windows).hasSize(1);
    }

    @Test
    void timeframesIbDoesNotServeAreRefused() {
        properties.getAlpaca().setTimeframe("1Hour");

        assertThatThrownBy(() -> data.fetchHistory("AAPL")).hasMessageContaining("1Min and 1Day");
        verifyNoInteractions(api);
    }

    @Test
    void sourceIsIb() {
        assertThat(data.source()).isEqualTo("ib");
    }
}
