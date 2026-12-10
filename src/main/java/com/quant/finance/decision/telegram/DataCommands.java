package com.quant.finance.decision.telegram;

import static com.quant.finance.decision.telegram.Html.bold;
import static com.quant.finance.decision.telegram.Html.esc;

import com.quant.finance.decision.data.MarketDataService;
import com.quant.finance.decision.service.UniverseService;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/** /universe, /universe_add, /universe_remove, /pull. */
@Slf4j
@Component
@RequiredArgsConstructor
public class DataCommands implements BotCommandSet {

    private final UniverseService universe;
    private final MarketDataService marketData;

    @Override
    public List<BotCommandSpec> commands() {
        return List.of(
                BotCommandSpec.of("universe", "/universe", "The symbols every strategy scans", this::list),
                BotCommandSpec.of(
                        "universe_add", "/universe_add SYMBOL...", "Add symbols (and fetch their data)", this::add),
                BotCommandSpec.of("universe_remove", "/universe_remove SYMBOL", "Remove a symbol", this::remove),
                BotCommandSpec.of("pull", "/pull SYMBOL...", "Re-fetch market data for symbols", this::pull));
    }

    private BotReply list(BotRequest request) {
        List<String> symbols = universe.get();
        return BotReply.text("<b>Universe</b>: " + symbols.size() + " symbol(s)\n" + esc(String.join(", ", symbols)));
    }

    private BotReply add(BotRequest request) {
        List<String> symbols = BotArgs.symbols(request.args(), 0);
        if (symbols.isEmpty()) {
            throw new IllegalArgumentException("Usage: /universe_add SYMBOL...");
        }
        return BotReply.confirm("Add " + String.join(", ", symbols) + " to the universe and fetch their data", () -> {
            universe.addAll(symbols);
            return "✅ Added to the universe.\n" + pullAll(symbols);
        });
    }

    private BotReply remove(BotRequest request) {
        String symbol = BotArgs.symbol(request.required(0, "/universe_remove SYMBOL"));
        if (!universe.get().contains(symbol)) {
            throw new IllegalArgumentException(symbol + " is not in the universe");
        }
        return BotReply.confirm("Remove " + symbol + " from the universe", () -> {
            universe.remove(symbol);
            return "✅ Removed " + bold(symbol) + " from the universe.";
        });
    }

    private BotReply pull(BotRequest request) {
        List<String> symbols = BotArgs.symbols(request.args(), 0);
        if (symbols.isEmpty()) {
            throw new IllegalArgumentException("Usage: /pull SYMBOL...");
        }
        return BotReply.confirm("Re-fetch market data for " + String.join(", ", symbols), () -> pullAll(symbols));
    }

    /** Refreshes each symbol; one failing does not stop the rest (as POST /api/market-data/pull). */
    private String pullAll(List<String> symbols) {
        StringBuilder out = new StringBuilder();
        for (String symbol : symbols) {
            try {
                out.append("📥 ")
                        .append(bold(symbol))
                        .append(": ")
                        .append(marketData.refresh(symbol))
                        .append(" bars\n");
            } catch (RuntimeException e) {
                log.warn("Telegram pull: {} failed — {}", symbol, e.toString());
                out.append("⚠️ ")
                        .append(bold(symbol))
                        .append(": ")
                        .append(esc(e.getMessage()))
                        .append('\n');
            }
        }
        return out.toString();
    }
}
