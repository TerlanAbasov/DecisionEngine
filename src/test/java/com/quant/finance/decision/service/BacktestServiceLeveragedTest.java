package com.quant.finance.decision.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.quant.finance.decision.config.ApplicationProperties;
import com.quant.finance.decision.data.MarketDataService;
import com.quant.finance.decision.dto.Dtos.LeveragedRequest;
import com.quant.finance.decision.repository.BacktestResultRepository;
import com.quant.finance.decision.repository.BacktestRunRepository;
import com.quant.finance.decision.repository.TradeRepository;
import java.time.LocalDate;
import java.util.concurrent.ExecutorService;
import org.junit.jupiter.api.Test;

class BacktestServiceLeveragedTest {

    private final MarketDataService marketData = mock(MarketDataService.class);

    private BacktestService service() {
        return new BacktestService(
                marketData,
                mock(StrategyService.class),
                mock(UniverseService.class),
                mock(JsonCodec.class),
                mock(BacktestRunRepository.class),
                mock(BacktestResultRepository.class),
                mock(TradeRepository.class),
                mock(ExecutorService.class),
                new ApplicationProperties());
    }

    private static LeveragedRequest request(String timeframe, Boolean intradayOnly) {
        return new LeveragedRequest(
                "orb",
                "qqq",
                "tqqq",
                "sqqq",
                null,
                LocalDate.of(2025, 1, 1),
                LocalDate.of(2025, 6, 30),
                null,
                null,
                null,
                timeframe,
                null,
                null,
                null,
                null,
                intradayOnly,
                null,
                null,
                null,
                null,
                null,
                null);
    }

    @Test
    void intradayRunsRejectFramesThatBlendPremarketIntoTheOpen() {
        for (String frame : new String[] {"1H", "1D"}) {
            IllegalArgumentException error =
                    assertThrows(IllegalArgumentException.class, () -> service().runLeveraged(request(frame, null)));
            assertTrue(error.getMessage().contains("intraday-only"), error.getMessage());
        }
        verifyNoInteractions(marketData);
    }
}
