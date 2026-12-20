package com.quant.finance.decision.autotrade;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.quant.finance.decision.autotrade.LiveDataSource.Base;
import com.quant.finance.decision.data.YahooChart;
import com.quant.finance.decision.strategy.BarSeries;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;

class YahooLiveDataTest {

    private static final Instant NOW = Instant.parse("2026-12-18T15:00:00Z");

    private final YahooChart yahoo = mock(YahooChart.class);
    private final YahooLiveData live = new YahooLiveData(yahoo, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void barsComeFromYahooAtTheBaseTimeframe() {
        Instant bar = NOW.minusSeconds(120);
        when(yahoo.bars(eq("AAPL"), eq("1Min"), any(), eq(NOW)))
                .thenReturn(List.of(new YahooChart.Bar(bar, 1, 2, 0.5, 1.5, 100)));

        BarSeries series = live.bars("AAPL", Base.MIN1, 5);

        assertThat(series.size()).isEqualTo(1);
        assertThat(series.date[0]).isEqualTo(bar);
        assertThat(series.close[0]).isEqualTo(1.5);
        verify(yahoo).bars("AAPL", "1Min", NOW.minusSeconds(5 * 86_400), NOW);
    }

    @Test
    void aSymbolWithoutAPriceIsLeftOut() {
        when(yahoo.price("AAPL")).thenReturn(201.0);
        when(yahoo.price("NOPE")).thenThrow(new IllegalStateException("Yahoo has no data for NOPE"));

        assertThat(live.latestPrices(List.of("AAPL", "NOPE")))
                .containsOnlyKeys("AAPL")
                .containsEntry("AAPL", 201.0);
    }
}
