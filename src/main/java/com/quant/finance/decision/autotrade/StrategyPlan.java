package com.quant.finance.decision.autotrade;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Which strategy runs on which tickers, for auto-trading and the plan backtest alike. While at least one row is active (on, with tickers)
 * auto-trading scans exactly these strategy-ticker pairs instead of the settings' strategy and symbol lists.
 */
public record StrategyPlan(List<Assignment> assignments) {

    /** One strategy and the tickers it runs on; a row that is off is kept but not traded or backtested. */
    public record Assignment(String strategy, List<String> symbols, boolean enabled) {}

    public static final StrategyPlan EMPTY = new StrategyPlan(List.of());

    static final int MAX_ROWS = 200;
    static final int MAX_SYMBOLS_PER_ROW = 500;

    public StrategyPlan {
        assignments = assignments == null ? List.of() : List.copyOf(assignments);
    }

    /** The rows that are on and have tickers, in order. */
    public List<Assignment> active() {
        return assignments.stream()
                .filter(row ->
                        row.enabled() && row.symbols() != null && !row.symbols().isEmpty())
                .toList();
    }

    /** True while the plan, not the settings' lists, decides what auto-trading scans. */
    public boolean inUse() {
        return !active().isEmpty();
    }

    /** Ticker to the strategies assigned to it, over the active rows. */
    public Map<String, List<String>> strategiesBySymbol() {
        Map<String, List<String>> out = new LinkedHashMap<>();
        for (Assignment row : active()) {
            for (String symbol : row.symbols()) {
                out.computeIfAbsent(symbol, s -> new ArrayList<>()).add(row.strategy());
            }
        }
        return out;
    }

    /** Strategy to its tickers, over the active rows. */
    public Map<String, List<String>> symbolsByStrategy() {
        Map<String, List<String>> out = new LinkedHashMap<>();
        for (Assignment row : active()) {
            out.put(row.strategy(), row.symbols());
        }
        return out;
    }

    /** How many strategy-ticker pairs the active rows hold. */
    public int pairs() {
        return active().stream().mapToInt(row -> row.symbols().size()).sum();
    }

    /** Distinct tickers over the active rows. */
    public int symbolCount() {
        return strategiesBySymbol().size();
    }

    /** This plan with names trimmed and tickers upper-cased, or IllegalArgumentException naming the first problem. */
    public StrategyPlan validated(Predicate<String> knownStrategy) {
        if (assignments.size() > MAX_ROWS) {
            throw new IllegalArgumentException("A plan holds at most " + MAX_ROWS + " strategies");
        }
        List<Assignment> out = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (Assignment row : assignments) {
            String name =
                    row == null || row.strategy() == null ? "" : row.strategy().trim();
            if (name.isEmpty()) {
                throw new IllegalArgumentException("Every plan row needs a strategy");
            }
            if (!knownStrategy.test(name)) {
                throw new IllegalArgumentException("Unknown strategy: " + name);
            }
            if (!seen.add(name)) {
                throw new IllegalArgumentException(
                        "Strategy " + name + " is in the plan twice; put all its tickers in one row");
            }
            Set<String> symbols = new LinkedHashSet<>();
            for (String raw : row.symbols() == null ? List.<String>of() : row.symbols()) {
                String symbol = raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT);
                if (symbol.isEmpty()) {
                    continue;
                }
                if (!AutoTradeSettings.SYMBOL.matcher(symbol).matches()) {
                    throw new IllegalArgumentException("Invalid symbol for " + name + ": " + symbol);
                }
                symbols.add(symbol);
            }
            if (symbols.isEmpty()) {
                throw new IllegalArgumentException("Pick at least one ticker for " + name);
            }
            if (symbols.size() > MAX_SYMBOLS_PER_ROW) {
                throw new IllegalArgumentException(
                        name + " has " + symbols.size() + " tickers; the most a row holds is " + MAX_SYMBOLS_PER_ROW);
            }
            out.add(new Assignment(name, List.copyOf(symbols), row.enabled()));
        }
        return new StrategyPlan(out);
    }
}
