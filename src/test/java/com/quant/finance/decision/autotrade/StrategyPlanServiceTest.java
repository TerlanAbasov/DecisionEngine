package com.quant.finance.decision.autotrade;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

import com.quant.finance.decision.autotrade.StrategyPlan.Assignment;
import com.quant.finance.decision.event.Events.StrategyPlanSavedEvent;
import com.quant.finance.decision.service.StrategyService;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

/** Saving replaces every row in order and is announced; a refused plan changes nothing. */
class StrategyPlanServiceTest {

    private final List<StrategyAssignmentEntity> stored = new ArrayList<>();
    private final List<Object> published = new ArrayList<>();
    private StrategyAssignmentRepository repo;
    private StrategyPlanService service;

    @BeforeEach
    void setUp() {
        repo = mock(StrategyAssignmentRepository.class);
        when(repo.findAllByOrderByPositionAsc()).thenAnswer(i -> List.copyOf(stored));
        doAnswer(i -> {
                    stored.clear();
                    return null;
                })
                .when(repo)
                .deleteAllInBatch();
        when(repo.saveAll(any())).thenAnswer(i -> {
            i.<Iterable<StrategyAssignmentEntity>>getArgument(0).forEach(stored::add);
            return List.copyOf(stored);
        });
        StrategyService strategies = mock(StrategyService.class);
        when(strategies.isStrategy(anyString())).thenAnswer(i -> !"nope".equals(i.getArgument(0)));
        ApplicationEventPublisher events = published::add;
        service = new StrategyPlanService(
                repo, strategies, Clock.fixed(Instant.parse("2026-12-20T10:00:00Z"), ZoneOffset.UTC), events);
    }

    @Test
    void savingReplacesEveryRowInOrderAndIsAnnounced() {
        service.replace(new StrategyPlan(List.of(new Assignment("old_one", List.of("SPY"), true))));
        StrategyPlan saved = service.replace(new StrategyPlan(List.of(
                new Assignment("kalman_trend", List.of("aaoi", "mull"), true),
                new Assignment("kama_trend", List.of("TQQQ"), false))));

        assertEquals(2, stored.size());
        assertEquals("kalman_trend", stored.get(0).getStrategyName());
        assertEquals("AAOI,MULL", stored.get(0).getSymbols());
        assertEquals(0, stored.get(0).getPosition());
        assertEquals(1, stored.get(1).getPosition());
        assertFalse(stored.get(1).isEnabled());
        assertEquals(saved, service.current());
        StrategyPlanSavedEvent event = (StrategyPlanSavedEvent) published.get(published.size() - 1);
        assertEquals(1, event.strategies());
        assertEquals(2, event.symbols());
        assertEquals(2, event.pairs());
    }

    @Test
    void theStoredPlanIsReadBackInOrder() {
        StrategyAssignmentEntity row = new StrategyAssignmentEntity();
        row.setStrategyName("ema_cross");
        row.setSymbols("NVDA, AMD");
        row.setEnabled(true);
        stored.add(row);
        assertEquals(
                new StrategyPlan(List.of(new Assignment("ema_cross", List.of("NVDA", "AMD"), true))),
                service.current());
    }

    @Test
    void aRefusedPlanChangesNothing() {
        service.replace(new StrategyPlan(List.of(new Assignment("kalman_trend", List.of("AAOI"), true))));
        assertThrows(
                IllegalArgumentException.class,
                () -> service.replace(new StrategyPlan(List.of(new Assignment("nope", List.of("AAPL"), true)))));
        assertEquals(1, stored.size());
        assertEquals("kalman_trend", service.current().assignments().get(0).strategy());
    }
}
