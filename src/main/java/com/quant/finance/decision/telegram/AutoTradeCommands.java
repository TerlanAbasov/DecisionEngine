package com.quant.finance.decision.telegram;

import static com.quant.finance.decision.telegram.Html.bold;
import static com.quant.finance.decision.telegram.Html.code;
import static com.quant.finance.decision.telegram.Html.esc;

import com.quant.finance.decision.autotrade.AutoTradeCommandEntity;
import com.quant.finance.decision.autotrade.AutoTradeCommandRepository;
import com.quant.finance.decision.autotrade.AutoTradeConfigService;
import com.quant.finance.decision.autotrade.AutoTradeJob;
import com.quant.finance.decision.autotrade.AutoTradeSettings;
import com.quant.finance.decision.autotrade.CommandLog;
import com.quant.finance.decision.autotrade.CommandSender;
import com.quant.finance.decision.autotrade.ExecutionEngineException;
import com.quant.finance.decision.autotrade.RunSummary;
import com.quant.finance.decision.autotrade.SessionGate;
import com.quant.finance.decision.autotrade.StrategyPlan;
import com.quant.finance.decision.autotrade.StrategyPlanService;
import com.quant.finance.decision.autotrade.TradeCommand;
import com.quant.finance.decision.config.ApplicationProperties;
import com.quant.finance.decision.controller.AutoTradeController;
import com.quant.finance.decision.dto.Dtos.SignalDto;
import com.quant.finance.decision.service.ScannerService;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/** /status, /autotrade, /commands, /forward: the auto-trading job from Telegram. */
@Component
@RequiredArgsConstructor
public class AutoTradeCommands implements BotCommandSet {

    private static final DateTimeFormatter TIME =
            DateTimeFormatter.ofPattern("MM-dd HH:mm", Locale.ROOT).withZone(ZoneId.of("UTC"));

    private final AutoTradeConfigService config;
    private final AutoTradeJob job;
    private final CommandLog commands;
    private final AutoTradeCommandRepository commandRepo;
    private final CommandSender sender;
    private final ScannerService scanner;
    private final ApplicationEventPublisher events;
    private final ApplicationProperties properties;
    private final Clock clock;
    private final StrategyPlanService plan;

    @Override
    public List<BotCommandSpec> commands() {
        return List.of(
                BotCommandSpec.of("status", "/status", "Auto-trading: switch, settings, last run, today", this::status),
                BotCommandSpec.of(
                        "autotrade", "/autotrade on|off", "Switch auto-trading (off works at once)", this::autotrade),
                BotCommandSpec.of("commands", "/commands [n]", "Last commands sent to ExecutionEngine", this::recent),
                BotCommandSpec.of(
                        "forward", "/forward STRATEGY SYMBOL", "Send a strategy's current signal now", this::forward));
    }

    /** What is scanned: the strategy plan while it is in use, else the settings' strategy and symbol lists. */
    static String scopeOf(AutoTradeSettings settings, StrategyPlan current) {
        if (current.inUse()) {
            return ", plan: " + current.active().size() + " strateg"
                    + (current.active().size() == 1 ? "y" : "ies")
                    + " on " + current.symbolCount() + " ticker" + (current.symbolCount() == 1 ? "" : "s") + " ("
                    + current.pairs() + " pair" + (current.pairs() == 1 ? "" : "s") + ")";
        }
        return ", strategies: "
                + (settings.strategyNames().isEmpty()
                        ? "all enabled"
                        : esc(settings.strategyNames().size()))
                + ", symbols: "
                + (settings.symbols().isEmpty()
                        ? "universe"
                        : esc(settings.symbols().size()));
    }

    /** "Session: Regular hours (…) · open until Wed 30 Dec 15:50 ET" or "· closed, opens …", with held signals. */
    private String sessionLine() {
        try {
            SessionGate.Status state = job.session();
            if (state == null) {
                return "";
            }
            StringBuilder line = new StringBuilder("Session: ").append(esc(state.session()));
            if (state.windowStart() != null) {
                line.append(
                        state.open()
                                ? " · <b>open</b> until " + esc(SessionGate.WHEN.format(state.windowEnd()))
                                : " · <b>closed</b>, opens " + esc(SessionGate.WHEN.format(state.windowStart())));
            }
            if (!state.hoursFromIb() && !"ALWAYS".equals(state.mode())) {
                line.append(" (weekday hours: IB calendar unavailable)");
            }
            if (state.heldSinceLastOpen() > 0) {
                line.append(" · ").append(state.heldSinceLastOpen()).append(" held");
            }
            return line.append('\n').toString();
        } catch (RuntimeException e) {
            return "";
        }
    }

    private BotReply status(BotRequest request) {
        AutoTradeSettings settings = config.current();
        StringBuilder out = new StringBuilder("🤖 <b>Auto-trading</b> ")
                .append(
                        settings.enabled()
                                ? "<b>ON</b> since " + esc(TIME.format(settings.enabledSince())) + " UTC"
                                : "<b>OFF</b>")
                .append('\n')
                .append("Quantity ")
                .append(esc(TelegramNotifier.qty(settings.quantity())))
                .append(", ")
                .append(esc(settings.orderType()))
                .append(' ')
                .append(esc(settings.tif()))
                .append(scopeOf(settings, plan.current()))
                .append(", max ")
                .append(settings.maxCommandsPerRun())
                .append("/run\n")
                .append("Checks every ")
                .append(job.tickSeconds())
                .append(" s")
                .append(job.running() ? " (running now)" : "")
                .append('\n')
                .append(sessionLine());
        RunSummary last = job.lastRun();
        if (last != null) {
            out.append("Last run ")
                    .append(esc(TIME.format(last.at())))
                    .append(" UTC: ")
                    .append(last.checked())
                    .append(" checked, ")
                    .append(last.flips())
                    .append(" flips, ")
                    .append(last.sent())
                    .append(" sent, ")
                    .append(last.rejected())
                    .append(" rejected, ")
                    .append(last.failed())
                    .append(" failed, ")
                    .append(last.skipped())
                    .append(" skipped")
                    .append(last.errors() > 0 ? ", " + last.errors() + " errors" : "")
                    .append('\n');
        }
        ZoneId zone = ZoneId.of(properties.getTelegram().getDailySummaryZone());
        List<AutoTradeCommandEntity> today = commandRepo.findByCreatedAtGreaterThanEqual(
                LocalDate.now(clock.withZone(zone)).atStartOfDay(zone).toInstant());
        Map<String, Long> byStatus = new TreeMap<>(today.stream()
                .collect(Collectors.groupingBy(AutoTradeCommandEntity::getStatus, Collectors.counting())));
        out.append("Today: ").append(today.size()).append(" command(s)");
        if (!byStatus.isEmpty()) {
            out.append(" — ")
                    .append(byStatus.entrySet().stream()
                            .map(e -> esc(e.getKey().toLowerCase(Locale.ROOT)) + " " + e.getValue())
                            .collect(Collectors.joining(", ")));
        }
        return BotReply.text(out.toString());
    }

    private BotReply autotrade(BotRequest request) {
        boolean on = BotArgs.onOff(request.arg(0), "/autotrade on|off");
        if (!on) {
            boolean wasOn = config.current().enabled();
            config.disable();
            return BotReply.text(wasOn ? "⏸ Auto-trading switched <b>OFF</b>." : "Auto-trading was already off.");
        }
        if (config.current().enabled()) {
            return BotReply.text("Auto-trading is already on.");
        }
        return BotReply.confirm(
                "Switch auto-trading ON (commands go to ExecutionEngine for bars completing from now)", () -> {
                    config.enable();
                    return "▶️ Auto-trading switched <b>ON</b>.";
                });
    }

    private BotReply recent(BotRequest request) {
        int count = BotArgs.intArg(request.arg(0), 10, 1, 30, "n");
        List<AutoTradeCommandEntity> rows = commands.page(0, count).getContent();
        if (rows.isEmpty()) {
            return BotReply.text("No commands yet.");
        }
        StringBuilder out = new StringBuilder("<b>Last ").append(rows.size()).append(" command(s)</b> (UTC)\n");
        for (AutoTradeCommandEntity row : rows) {
            out.append(esc(TIME.format(row.getCreatedAt())))
                    .append(' ')
                    .append("BUY".equals(row.getSide()) ? "🟢" : "🔴")
                    .append(' ')
                    .append(bold(row.getSymbol()))
                    .append(" ×")
                    .append(esc(TelegramNotifier.qty(row.getQuantity())))
                    .append(' ')
                    .append(code(row.getStrategy()))
                    .append(' ')
                    .append(esc(row.getStatus()))
                    .append('\n');
        }
        return BotReply.text(out.toString());
    }

    private BotReply forward(BotRequest request) {
        String usage = "/forward STRATEGY SYMBOL";
        String strategy = request.required(0, usage);
        String symbol = BotArgs.symbol(request.required(1, usage));
        SignalDto signal = scanner.scan(List.of(symbol), true, null).stream()
                .filter(s -> s.strategy().equals(strategy))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("No current signal for " + strategy + " on " + symbol
                        + " (is the strategy enabled? see /strategies)"));
        if (!"LONG".equals(signal.signal()) && !"SHORT".equals(signal.signal())) {
            throw new IllegalArgumentException(
                    strategy + " is " + signal.signal() + " on " + symbol + ": nothing to forward");
        }
        AutoTradeSettings settings = config.current();
        String side = "LONG".equals(signal.signal()) ? "BUY" : "SELL";
        String description = "Forward " + strategy + " " + signal.signal() + " on " + symbol + " to ExecutionEngine as "
                + side + " ×" + TelegramNotifier.qty(settings.quantity()) + " " + settings.orderType();
        return BotReply.confirm(description, () -> {
            AutoTradeSettings now = config.current();
            try {
                String reply = sender.sendOrThrow(TradeCommand.of(signal, now));
                events.publishEvent(AutoTradeController.manualForward(signal, now, "SENT", reply));
                return "✅ Sent " + side + " " + bold(symbol) + ": " + esc(reply);
            } catch (ExecutionEngineException e) {
                events.publishEvent(AutoTradeController.manualForward(signal, now, "FAILED", e.getMessage()));
                return "❗ ExecutionEngine: " + esc(e.getMessage());
            }
        });
    }
}
