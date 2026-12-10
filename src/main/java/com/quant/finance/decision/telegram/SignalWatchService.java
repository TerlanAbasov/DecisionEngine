package com.quant.finance.decision.telegram;

import com.quant.finance.decision.service.StrategyService;
import java.time.Clock;
import java.util.List;
import java.util.Locale;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The watched strategies (on one symbol or the whole universe) whose new signals go to Telegram. */
@Slf4j
@Service
@RequiredArgsConstructor
public class SignalWatchService {

    private final SignalWatchRepository repo;
    private final StrategyService strategies;
    private final Clock clock;

    @Transactional(readOnly = true)
    public List<SignalWatchEntity> list() {
        return repo.findAllByOrderByStrategyAscSymbolAsc();
    }

    /** Adds the watch (false when it already exists); {@code symbol} null = the whole universe. */
    @Transactional
    public boolean add(String strategy, String symbol, String actor) {
        String name = strategy.trim();
        if (!strategies.isStrategy(name)) {
            throw new IllegalArgumentException("Unknown strategy: " + name + " (see /strategies)");
        }
        String sym = symbol == null || symbol.isBlank() ? null : symbol.trim().toUpperCase(Locale.ROOT);
        if (find(name, sym) != null) {
            return false;
        }
        SignalWatchEntity watch = new SignalWatchEntity();
        watch.setStrategy(name);
        watch.setSymbol(sym);
        watch.setCreatedBy(actor);
        watch.setCreatedAt(clock.instant());
        repo.save(watch);
        log.info("Signal watch added: {} on {}", name, sym == null ? "universe" : sym);
        return true;
    }

    @Transactional
    public boolean remove(String strategy, String symbol) {
        String sym = symbol == null || symbol.isBlank() ? null : symbol.trim().toUpperCase(Locale.ROOT);
        SignalWatchEntity watch = find(strategy.trim(), sym);
        if (watch == null) {
            return false;
        }
        repo.delete(watch);
        log.info("Signal watch removed: {} on {}", watch.getStrategy(), sym == null ? "universe" : sym);
        return true;
    }

    private SignalWatchEntity find(String strategy, String symbol) {
        return (symbol == null
                        ? repo.findByStrategyAndSymbolIsNull(strategy)
                        : repo.findByStrategyAndSymbol(strategy, symbol))
                .orElse(null);
    }
}
