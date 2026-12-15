package com.quant.finance.decision.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

import com.quant.finance.decision.entity.StrategyConfigEntity;
import com.quant.finance.decision.repository.StrategyConfigRepository;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class StrategyServiceSeedTest {

    @Test
    void intradayStrategiesAreSeededDisabledSoAutoTradingNeverPicksThemUpByItself() {
        StrategyConfigRepository repo = mock(StrategyConfigRepository.class);
        when(repo.findByName(anyString())).thenReturn(Optional.empty());
        List<StrategyConfigEntity> saved = new ArrayList<>();
        when(repo.save(any(StrategyConfigEntity.class))).thenAnswer(call -> {
            saved.add(call.getArgument(0));
            return call.getArgument(0);
        });

        new StrategyService(repo, mock(JsonCodec.class)).seed();

        List<StrategyConfigEntity> intraday = saved.stream()
                .filter(config -> "intraday".equals(config.getCategory()))
                .toList();
        assertEquals(3, intraday.size());
        for (StrategyConfigEntity config : intraday) {
            assertFalse(config.isEnabled(), config.getName());
            assertEquals("M5", config.getRecommendedTimeframe(), config.getName());
        }
        assertTrue(
                saved.stream()
                        .filter(config -> "trend".equals(config.getCategory()))
                        .allMatch(StrategyConfigEntity::isEnabled),
                "other categories are still seeded enabled");
    }
}
