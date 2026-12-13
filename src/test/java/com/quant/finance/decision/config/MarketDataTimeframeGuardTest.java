package com.quant.finance.decision.config;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.quant.finance.decision.repository.PriceBarRepository;
import org.junit.jupiter.api.Test;

class MarketDataTimeframeGuardTest {

    @Test
    void dropsBarsOfOtherIntervalsWhateverTheirChannel() {
        PriceBarRepository repo = mock(PriceBarRepository.class);
        ApplicationProperties properties = new ApplicationProperties();
        properties.getAlpaca().setTimeframe("1Min");

        new MarketDataTimeframeGuard(repo, properties).run();

        verify(repo).deleteByTimeframeNot("1Min");
    }
}
