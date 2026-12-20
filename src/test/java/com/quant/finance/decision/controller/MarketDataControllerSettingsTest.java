package com.quant.finance.decision.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.quant.finance.decision.controller.MarketDataController.MarketDataSettingsDto;
import com.quant.finance.decision.controller.MarketDataController.MarketDataSettingsRequest;
import com.quant.finance.decision.data.IbkrStatus;
import com.quant.finance.decision.data.MarketDataChannel;
import com.quant.finance.decision.data.MarketDataService;
import com.quant.finance.decision.data.MarketDataSettings;
import com.quant.finance.decision.data.MarketDataSettingsService;
import com.quant.finance.decision.data.YahooChart;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class MarketDataControllerSettingsTest {

    private static final IbkrStatus CONNECTED = new IbkrStatus(true, true, null);
    private static final YahooChart.YahooStatus YAHOO_UP =
            new YahooChart.YahooStatus(true, null, Instant.parse("2026-12-20T10:00:00Z"));

    private MarketDataSettingsService settings;
    private MarketDataController controller;

    @BeforeEach
    void setUp() {
        settings = mock(MarketDataSettingsService.class);
        YahooChart yahoo = mock(YahooChart.class);
        controller = new MarketDataController(mock(MarketDataService.class), settings, yahoo);
        when(settings.ibkrStatus()).thenReturn(CONNECTED);
        when(yahoo.status()).thenReturn(YAHOO_UP);
    }

    @Test
    void settingsShowBothChannelsTheChoicesAndIbkrStatus() {
        Instant at = Instant.parse("2026-12-13T10:00:00Z");
        when(settings.current())
                .thenReturn(new MarketDataSettings(MarketDataChannel.IBKR, MarketDataChannel.ALPACA, at, "admin"));

        MarketDataSettingsDto dto = controller.settings();

        assertThat(dto.backtestChannel()).isEqualTo(MarketDataChannel.IBKR);
        assertThat(dto.liveChannel()).isEqualTo(MarketDataChannel.ALPACA);
        assertThat(dto.updatedAt()).isEqualTo(at);
        assertThat(dto.updatedBy()).isEqualTo("admin");
        assertThat(dto.channels())
                .containsExactly(MarketDataChannel.ALPACA, MarketDataChannel.IBKR, MarketDataChannel.YAHOO);
        assertThat(dto.ibkr()).isEqualTo(CONNECTED);
        assertThat(dto.yahoo()).isEqualTo(YAHOO_UP);
    }

    @Test
    void anUpdateTakesChannelNamesInAnyCase() {
        when(settings.update(MarketDataChannel.ALPACA, MarketDataChannel.IBKR))
                .thenReturn(new MarketDataSettings(MarketDataChannel.ALPACA, MarketDataChannel.IBKR, null, "admin"));

        MarketDataSettingsDto dto = controller.updateSettings(new MarketDataSettingsRequest("alpaca", "Ibkr"));

        assertThat(dto.liveChannel()).isEqualTo(MarketDataChannel.IBKR);
        verify(settings).update(MarketDataChannel.ALPACA, MarketDataChannel.IBKR);
    }

    @Test
    void unknownOrMissingChannelsAreRejectedWithoutSaving() {
        assertThatThrownBy(() -> controller.updateSettings(new MarketDataSettingsRequest("GOOGLE", "IBKR")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> controller.updateSettings(new MarketDataSettingsRequest("IBKR", null)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> controller.updateSettings(null)).isInstanceOf(IllegalArgumentException.class);
        verify(settings, never()).update(any(), any());
    }
}
