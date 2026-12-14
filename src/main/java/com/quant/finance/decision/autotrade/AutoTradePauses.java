package com.quant.finance.decision.autotrade;

import com.quant.finance.decision.service.StrategyService;
import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Strategies and symbols auto-trading skips while it stays switched on: a pause is narrower than switching the job
 * off, and is kept across restarts. Read on every tick, so the sets are cached and reloaded after each change.
 */
@Slf4j
@Service
public class AutoTradePauses {

    public enum Kind {
        STRATEGY,
        SYMBOL
    }

    /** One pause as the API shows it. */
    public record Pause(Kind kind, String name, String pausedBy, Instant pausedAt) {}

    private static final Pattern SYMBOL = Pattern.compile("[A-Z][A-Z0-9.\\-]{0,9}");

    private final AutoTradePauseRepository repo;
    private final StrategyService strategies;
    private final ApplicationEventPublisher events;
    private final Clock clock;
    private volatile Set<String> pausedStrategies;
    private volatile Set<String> pausedSymbols;

    public AutoTradePauses(
            AutoTradePauseRepository repo, StrategyService strategies, ApplicationEventPublisher events, Clock clock) {
        this.repo = repo;
        this.strategies = strategies;
        this.events = events;
        this.clock = clock;
    }

    public boolean strategyPaused(String strategy) {
        return loaded(Kind.STRATEGY).contains(strategy);
    }

    public boolean symbolPaused(String symbol) {
        return loaded(Kind.SYMBOL).contains(symbol);
    }

    public List<Pause> list() {
        return repo.findAll().stream()
                .map(row -> new Pause(Kind.valueOf(row.getKind()), row.getName(), row.getPausedBy(), row.getPausedAt()))
                .sorted(Comparator.comparing(Pause::kind).thenComparing(Pause::name))
                .toList();
    }

    /** Pauses it (nothing changes if it already is); returns the name as stored. */
    @Transactional
    public synchronized String pause(Kind kind, String rawName, String actor) {
        String name = normalised(kind, rawName);
        if (repo.findByKindAndName(kind.name(), name).isEmpty()) {
            AutoTradePauseEntity row = new AutoTradePauseEntity();
            row.setKind(kind.name());
            row.setName(name);
            row.setPausedBy(actor);
            row.setPausedAt(clock.instant());
            repo.save(row);
            log.info("Auto-trading: {} {} paused by {}", kind, name, actor);
            events.publishEvent(new LiveIncident(
                    LiveIncident.Kind.PAUSE,
                    kind == Kind.SYMBOL ? name : null,
                    "Paused " + kind.name().toLowerCase(Locale.ROOT) + " " + name + " by " + actor,
                    clock.instant()));
        }
        reload();
        return name;
    }

    /** Resumes it; false when it was not paused. */
    @Transactional
    public synchronized boolean resume(Kind kind, String rawName, String actor) {
        String name = normalised(kind, rawName);
        var row = repo.findByKindAndName(kind.name(), name);
        if (row.isEmpty()) {
            return false;
        }
        repo.delete(row.get());
        log.info("Auto-trading: {} {} resumed by {}", kind, name, actor);
        events.publishEvent(new LiveIncident(
                LiveIncident.Kind.PAUSE,
                kind == Kind.SYMBOL ? name : null,
                "Resumed " + kind.name().toLowerCase(Locale.ROOT) + " " + name + " by " + actor,
                clock.instant()));
        reload();
        return true;
    }

    private String normalised(Kind kind, String rawName) {
        String name = rawName == null ? "" : rawName.trim();
        if (kind == Kind.SYMBOL) {
            name = name.toUpperCase(Locale.ROOT);
            if (!SYMBOL.matcher(name).matches()) {
                throw new IllegalArgumentException("Invalid symbol: " + rawName);
            }
            return name;
        }
        if (name.isEmpty() || !strategies.isStrategy(name)) {
            throw new IllegalArgumentException("Unknown strategy: " + rawName);
        }
        return name;
    }

    private Set<String> loaded(Kind kind) {
        if (pausedStrategies == null || pausedSymbols == null) {
            reload();
        }
        return kind == Kind.STRATEGY ? pausedStrategies : pausedSymbols;
    }

    private synchronized void reload() {
        List<AutoTradePauseEntity> rows = repo.findAll();
        pausedStrategies = names(rows, Kind.STRATEGY);
        pausedSymbols = names(rows, Kind.SYMBOL);
    }

    private static Set<String> names(List<AutoTradePauseEntity> rows, Kind kind) {
        return rows.stream()
                .filter(row -> kind.name().equals(row.getKind()))
                .map(AutoTradePauseEntity::getName)
                .collect(Collectors.toUnmodifiableSet());
    }
}
