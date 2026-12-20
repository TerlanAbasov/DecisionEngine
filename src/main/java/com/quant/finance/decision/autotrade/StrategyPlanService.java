package com.quant.finance.decision.autotrade;

import com.quant.finance.decision.event.Actor;
import com.quant.finance.decision.event.Events.StrategyPlanSavedEvent;
import com.quant.finance.decision.service.StrategyService;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Loads and saves the strategy plan (which strategy runs on which tickers); auto-trading reads {@link #current()} on every scan. */
@Service
@Slf4j
@RequiredArgsConstructor
public class StrategyPlanService {

    private final StrategyAssignmentRepository repo;
    private final StrategyService strategies;
    private final Clock clock;
    private final ApplicationEventPublisher events;
    private volatile StrategyPlan cached;

    public StrategyPlan current() {
        StrategyPlan plan = cached;
        return plan != null ? plan : load();
    }

    private synchronized StrategyPlan load() {
        if (cached == null) {
            List<StrategyPlan.Assignment> rows = new ArrayList<>();
            for (StrategyAssignmentEntity entity : repo.findAllByOrderByPositionAsc()) {
                rows.add(new StrategyPlan.Assignment(
                        entity.getStrategyName(), csv(entity.getSymbols()), entity.isEnabled()));
            }
            cached = new StrategyPlan(rows);
        }
        return cached;
    }

    /** Replaces the whole plan with {@code edited} once it validates; the running job uses it from its next scan. */
    @Transactional
    public synchronized StrategyPlan replace(StrategyPlan edited) {
        StrategyPlan plan = (edited == null ? StrategyPlan.EMPTY : edited).validated(strategies::isStrategy);
        String user = Actor.current();
        Instant now = clock.instant();
        try {
            repo.deleteAllInBatch();
            List<StrategyAssignmentEntity> rows = new ArrayList<>();
            int position = 0;
            for (StrategyPlan.Assignment row : plan.assignments()) {
                StrategyAssignmentEntity entity = new StrategyAssignmentEntity();
                entity.setStrategyName(row.strategy());
                entity.setSymbols(String.join(",", row.symbols()));
                entity.setEnabled(row.enabled());
                entity.setPosition(position++);
                entity.setUpdatedBy(user);
                entity.setUpdatedAt(now);
                rows.add(entity);
            }
            repo.saveAll(rows);
        } catch (RuntimeException e) {
            cached = null;
            throw e;
        }
        cached = plan;
        log.info(
                "Strategy plan saved by {}: {} row(s), {} active, {} ticker(s), {} pair(s)",
                user,
                plan.assignments().size(),
                plan.active().size(),
                plan.symbolCount(),
                plan.pairs());
        events.publishEvent(new StrategyPlanSavedEvent(plan.active().size(), plan.symbolCount(), plan.pairs(), user));
        return plan;
    }

    private static List<String> csv(String commaSeparated) {
        return commaSeparated == null || commaSeparated.isBlank()
                ? List.of()
                : Arrays.stream(commaSeparated.split(","))
                        .map(String::trim)
                        .filter(x -> !x.isEmpty())
                        .toList();
    }
}
