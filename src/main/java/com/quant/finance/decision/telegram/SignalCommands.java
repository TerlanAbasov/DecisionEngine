package com.quant.finance.decision.telegram;

import static com.quant.finance.decision.telegram.Html.bold;
import static com.quant.finance.decision.telegram.Html.code;
import static com.quant.finance.decision.telegram.Html.esc;

import com.quant.finance.decision.dto.Dtos.SignalDto;
import com.quant.finance.decision.service.ScannerService;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** /signals, /scan, /watch, /unwatch, /watches. */
@Component
@RequiredArgsConstructor
public class SignalCommands implements BotCommandSet {

    static final int MAX_LISTED = 25;

    private final ScannerService scanner;
    private final SignalWatchService watches;

    @Override
    public List<BotCommandSpec> commands() {
        return List.of(
                BotCommandSpec.of(
                        "signals", "/signals [SYMBOL]", "Latest stored signals (new ones first)", this::signals),
                BotCommandSpec.of("scan", "/scan [SYMBOLS]", "Scan now (default: the universe)", this::scan),
                BotCommandSpec.of(
                        "watch", "/watch STRATEGY [SYMBOL]", "Alert me when this strategy flips", this::watch),
                BotCommandSpec.of("unwatch", "/unwatch STRATEGY [SYMBOL]", "Stop a watch", this::unwatch),
                BotCommandSpec.of("watches", "/watches", "What is watched", this::list));
    }

    private BotReply signals(BotRequest request) {
        String symbol = request.arg(0) == null ? null : BotArgs.symbol(request.arg(0));
        List<SignalDto> found = scanner.latest().stream()
                .filter(s -> symbol == null || symbol.equals(s.symbol()))
                .filter(s -> !"FLAT".equals(s.signal()))
                .toList();
        return BotReply.text(render(found, "Latest signals" + (symbol == null ? "" : " for " + symbol)));
    }

    private BotReply scan(BotRequest request) {
        List<String> symbols = BotArgs.symbols(request.args(), 0);
        List<SignalDto> found = scanner.scan(symbols.isEmpty() ? null : symbols, false, null).stream()
                .filter(s -> !"FLAT".equals(s.signal()))
                .toList();
        return BotReply.text(
                render(found, "Scan of " + (symbols.isEmpty() ? "the universe" : String.join(", ", symbols))));
    }

    static String render(List<SignalDto> signals, String title) {
        if (signals.isEmpty()) {
            return esc(title) + ": no LONG or SHORT signals.";
        }
        List<SignalDto> sorted = signals.stream()
                .sorted(Comparator.comparing(SignalDto::isNew)
                        .reversed()
                        .thenComparing(SignalDto::symbol)
                        .thenComparing(SignalDto::strategy))
                .toList();
        StringBuilder out = new StringBuilder("<b>")
                .append(esc(title))
                .append("</b>: ")
                .append(sorted.size())
                .append(" signal(s)\n");
        for (SignalDto s : sorted.subList(0, Math.min(MAX_LISTED, sorted.size()))) {
            out.append("LONG".equals(s.signal()) ? "🟢 " : "🔴 ")
                    .append(bold(s.symbol()))
                    .append(' ')
                    .append(code(s.strategy()))
                    .append(' ')
                    .append(esc(s.timeframe() == null ? "" : s.timeframe().toLowerCase(Locale.ROOT)))
                    .append(s.isNew() ? " 🆕" : " (" + s.bars() + " bars)")
                    .append('\n');
        }
        if (sorted.size() > MAX_LISTED) {
            out.append("… and ").append(sorted.size() - MAX_LISTED).append(" more (see EngineUI → Scanner)");
        }
        return out.toString();
    }

    private BotReply watch(BotRequest request) {
        String strategy = request.required(0, "/watch STRATEGY [SYMBOL]");
        String symbol = request.arg(1) == null ? null : BotArgs.symbol(request.arg(1));
        boolean added = watches.add(strategy, symbol, request.actor());
        String what = code(strategy) + " on " + (symbol == null ? "the universe" : bold(symbol));
        return BotReply.text(added ? "👀 Watching " + what + "." : "Already watching " + what + ".");
    }

    private BotReply unwatch(BotRequest request) {
        String strategy = request.required(0, "/unwatch STRATEGY [SYMBOL]");
        String symbol = request.arg(1) == null ? null : BotArgs.symbol(request.arg(1));
        boolean removed = watches.remove(strategy, symbol);
        return BotReply.text(removed ? "Stopped watching " + code(strategy) + "." : "No such watch. See /watches.");
    }

    private BotReply list(BotRequest request) {
        List<SignalWatchEntity> all = watches.list();
        if (all.isEmpty()) {
            return BotReply.text("Nothing is watched. Add one with " + code("/watch STRATEGY [SYMBOL]") + ".");
        }
        StringBuilder out = new StringBuilder("<b>Watched</b>\n");
        for (SignalWatchEntity watch : all) {
            out.append("• ")
                    .append(code(watch.getStrategy()))
                    .append(" on ")
                    .append(watch.getSymbol() == null ? "universe" : bold(watch.getSymbol()))
                    .append(" (by ")
                    .append(esc(watch.getCreatedBy()))
                    .append(")\n");
        }
        return BotReply.text(out.toString());
    }
}
