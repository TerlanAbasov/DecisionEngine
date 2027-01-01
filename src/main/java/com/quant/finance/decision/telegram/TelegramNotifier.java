package com.quant.finance.decision.telegram;

import static com.quant.finance.decision.telegram.Html.bold;
import static com.quant.finance.decision.telegram.Html.code;
import static com.quant.finance.decision.telegram.Html.esc;

import com.quant.finance.decision.autotrade.LiveIncident;
import com.quant.finance.decision.client.AlpacaCalls;
import com.quant.finance.decision.event.Events.AlpacaErrorEvent;
import com.quant.finance.decision.event.Events.AutoTradeCommandEvent;
import com.quant.finance.decision.event.Events.AutoTradeSessionOpenedEvent;
import com.quant.finance.decision.event.Events.AutoTradeSettingsSavedEvent;
import com.quant.finance.decision.event.Events.AutoTradeSwitchedEvent;
import com.quant.finance.decision.event.Events.BacktestJobFinishedEvent;
import com.quant.finance.decision.event.Events.SecurityEvent;
import com.quant.finance.decision.event.Events.SecurityKind;
import com.quant.finance.decision.event.Events.SignalFlipEvent;
import com.quant.finance.decision.event.Events.StrategyPlanSavedEvent;
import com.quant.finance.decision.telegram.TelegramApi.Button;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Lazy;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Turns DecisionEngine's events into Telegram messages for the notification chat. Listeners run after the publishing transaction (if any) has
 * committed, only queue a message (see {@link TelegramSender}), and never throw. Alerts that could repeat every tick are throttled.
 */
@Slf4j
@Component
public class TelegramNotifier {

    static final Duration EXECUTION_ENGINE_ALERT_EVERY = Duration.ofMinutes(15);
    static final Duration SKIPPED_ALERT_EVERY = Duration.ofMinutes(5);
    static final Duration ALPACA_ALERT_EVERY = Duration.ofMinutes(30);
    static final Duration FAILED_LOGIN_WINDOW = Duration.ofMinutes(10);
    static final int FAILED_LOGIN_ALERT_AT = 3;

    private final TelegramSender sender;
    private final DailyCounters counters;
    private final Clock clock;
    private final Environment environment;
    private final Map<String, Deque<Instant>> failedLogins = new ConcurrentHashMap<>();
    private final ButtonCommands buttons;
    /** Whether the market is open, so a data gap outside it isn't sent. */
    @Lazy
    @Autowired(required = false)
    private com.quant.finance.decision.autotrade.MarketCalendar calendar;

    static final Duration BEHIND_ALERT_EVERY = Duration.ofMinutes(15);
    static final Duration GAP_ALERT_EVERY = Duration.ofMinutes(15);
    static final Duration STORE_ALERT_EVERY = Duration.ofMinutes(30);

    public TelegramNotifier(
            TelegramSender sender,
            DailyCounters counters,
            Clock clock,
            Environment environment,
            ApplicationEventPublisher events,
            ButtonCommands buttons) {
        this.buttons = buttons;
        this.sender = sender;
        this.counters = counters;
        this.clock = clock;
        this.environment = environment;
        // Alpaca calls are static helpers; this bridges their failures into events
        AlpacaCalls.onFailure(e -> events.publishEvent(new AlpacaErrorEvent(e.status(), e.getMessage())));
    }

    // ---- A1 / A2: auto-trade commands ------------------------------------------------------------------------------

    @TransactionalEventListener(fallbackExecution = true)
    public void on(AutoTradeCommandEvent event) {
        if ("SKIPPED".equals(event.status())) {
            sender.notifyThrottled(
                    "autotrade-skipped",
                    SKIPPED_ALERT_EVERY,
                    "⏭ Auto-trading skipped commands: " + esc(event.response())
                            + "\n(e.g. " + esc(event.side() + " " + event.symbol() + " · " + event.strategy())
                            + "). Raise the limit in EngineUI → Auto Trading if this is expected.");
            return;
        }
        sender.notify(
                commandMessage(event), event.manual() ? List.of() : signalButtons(event.strategy(), event.symbol()));
        if ("FAILED".equals(event.status())) {
            sender.notifyThrottled(
                    "execution-engine-down",
                    EXECUTION_ENGINE_ALERT_EVERY,
                    "🚨 <b>ExecutionEngine problem</b>: " + esc(event.response())
                            + "\nCommands may not be reaching the broker. Further alerts are muted for "
                            + EXECUTION_ENGINE_ALERT_EVERY.toMinutes() + " min.");
        }
    }

    static String commandMessage(AutoTradeCommandEvent event) {
        String icon =
                switch (event.status()) {
                    case "SENT" -> "✅";
                    case "REJECTED" -> "⛔";
                    case "IGNORED" -> "ℹ️";
                    default -> "❗";
                };
        String side = "BUY".equals(event.side()) ? "🟢 BUY" : "🔴 SELL";
        String price = event.limitPrice() == null
                ? esc(event.orderType())
                : esc(event.orderType()) + " @ " + esc(String.format(Locale.ROOT, "%.4f", event.limitPrice()));
        String who = event.manual() ? "Manual forward by " + bold(event.actor()) : "Auto-trading";
        return icon + " " + who + ": " + side + " " + bold(event.symbol()) + " ×" + esc(qty(event.quantity())) + " "
                + price
                + "\n" + code(event.strategy()) + " · " + esc(event.timeframe())
                + "\n" + esc(event.status())
                + (event.response() == null || event.response().isBlank() ? "" : ": " + esc(event.response()));
    }

    // ---- A3: switch and settings
    // -------------------------------------------------------------------------------------

    @TransactionalEventListener(fallbackExecution = true)
    public void on(AutoTradeSwitchedEvent event) {
        sender.notify((event.enabled() ? "▶️ Auto-trading switched <b>ON</b>" : "⏸ Auto-trading switched <b>OFF</b>")
                + " by " + bold(event.actor()));
    }

    @TransactionalEventListener(fallbackExecution = true)
    public void on(AutoTradeSettingsSavedEvent event) {
        sender.notify("⚙️ Auto-trading settings saved by " + bold(event.actor()) + "\nQuantity "
                + esc(qty(event.quantity())) + ", "
                + esc(event.orderType()) + " " + esc(event.tif()) + ", strategies: " + scope(event.strategies())
                + ", symbols: "
                + scope(event.symbols()) + ", max " + event.maxCommandsPerRun() + " commands per run"
                + (event.session() == null ? "" : "\nSession: " + esc(event.session())));
    }

    @EventListener
    public void on(AutoTradeSessionOpenedEvent event) {
        sender.notify(sessionOpenedMessage(event));
    }

    static String sessionOpenedMessage(AutoTradeSessionOpenedEvent event) {
        return "🔔 Auto-trading window open: " + esc(event.session()) + ", commands go out until "
                + esc(com.quant.finance.decision.autotrade.SessionGate.WHEN.format(event.closesAt())) + ".\n"
                + (event.held() == 0
                        ? "No signals were held while it was closed."
                        : event.held() + " signal" + (event.held() == 1 ? " was" : "s were")
                                + " held while it was closed (not sent; waiting for fresh ones).");
    }

    @TransactionalEventListener(fallbackExecution = true)
    public void on(StrategyPlanSavedEvent event) {
        sender.notify(
                event.strategies() == 0
                        ? "🗺 Strategy plan cleared by " + bold(event.actor())
                                + "\nAuto-trading uses the settings' strategy and symbol lists again."
                        : "🗺 Strategy plan saved by " + bold(event.actor()) + "\n" + event.strategies() + " strateg"
                                + (event.strategies() == 1 ? "y" : "ies") + " on " + event.symbols() + " ticker"
                                + (event.symbols() == 1 ? "" : "s") + ", " + event.pairs() + " pair"
                                + (event.pairs() == 1 ? "" : "s") + ". Auto-trading scans only these.");
    }

    // ---- A4: backtest jobs
    // -------------------------------------------------------------------------------------------

    @TransactionalEventListener(fallbackExecution = true)
    public void on(BacktestJobFinishedEvent event) {
        switch (event.status()) {
            case "COMPLETED" -> counters.jobsCompleted.incrementAndGet();
            case "FAILED" -> counters.jobsFailed.incrementAndGet();
            default -> {}
        }
        sender.notify(jobMessage(event));
    }

    static String jobMessage(BacktestJobFinishedEvent event) {
        String icon =
                switch (event.status()) {
                    case "COMPLETED" -> "🏁";
                    case "CANCELLED" -> "🚫";
                    default -> "❗";
                };
        StringBuilder out = new StringBuilder(icon + " Backtest "
                + esc(event.status().toLowerCase(Locale.ROOT)) + ": "
                + bold(event.title()) + "\n" + esc(event.kind()) + " · " + duration(event.elapsedMs())
                + " · started by "
                + esc(event.startedBy()));
        Map<String, Double> metrics = event.metrics();
        if (metrics != null && !metrics.isEmpty()) {
            out.append("\nReturn ")
                    .append(pct(metrics.get("totalReturnPct")))
                    .append(" · Sharpe ")
                    .append(num(metrics.get("sharpe")))
                    .append(" · Max DD ")
                    .append(pct(metrics.get("maxDrawdownPct")));
        }
        if (event.error() != null) {
            out.append("\n").append(esc(event.error()));
        }
        out.append("\nJob ").append(code(event.id()));
        return out.toString();
    }

    // ---- A5: watched signals
    // -----------------------------------------------------------------------------------------

    @EventListener
    public void on(SignalFlipEvent event) {
        counters.watchedFlips.incrementAndGet();
        String side = "BUY".equals(event.side()) ? "🟢 LONG" : "🔴 SHORT";
        sender.notify(
                "👀 Signal: " + side + " " + bold(event.symbol()) + " @ "
                        + esc(String.format(Locale.ROOT, "%.4f", event.close()))
                        + "\n" + code(event.strategy()) + " · " + esc(event.timeframe()) + " · bar "
                        + esc(event.barOpen())
                        + "\nForward it: " + code("/forward " + event.strategy() + " " + event.symbol()),
                signalButtons(event.strategy(), event.symbol()));
    }

    /** Under a signal or command: ✅ (takes the buttons away), a chart, and pausing its strategy or symbol. */
    List<List<Button>> signalButtons(String strategy, String symbol) {
        return List.of(
                List.of(
                        new Button("✅ OK", CommandRouter.ACK),
                        buttons.button("📈 Chart", "chart " + symbol + " " + strategy)),
                List.of(
                        buttons.button("⏸ Strategy", "pause strategy " + strategy),
                        buttons.button("⏸ " + symbol, "pause symbol " + symbol)));
    }

    // ---- A8: live trading health
    // -------------------------------------------------------------------------------------

    @EventListener
    public void on(LiveIncident incident) {
        String detail = esc(incident.detail());
        switch (incident.kind()) {
            case STREAM_DOWN ->
                sender.notify(
                        "🔴 <b>Live data stream down</b>\n" + detail
                                + "\nCheck ExecutionEngine (/streams in its bot). You hear again when it is back.",
                        List.of(List.of(BotReply.command("📡 Live status", "live"))));
            case STREAM_UP -> sender.notify("🟢 <b>Live data stream back</b>\n" + detail);
            case BEHIND ->
                sender.notifyThrottled(
                        "live-behind",
                        BEHIND_ALERT_EVERY,
                        "🐢 <b>Live bars behind</b>\n" + detail + "\nSame alerts muted for "
                                + BEHIND_ALERT_EVERY.toMinutes() + " min."
                                + (incident.symbol() == null
                                        ? ""
                                        : "\nRestart its stream: " + code("/resubscribe " + incident.symbol())));
            case GAP, RESET -> {
                if (calendar != null && !calendar.regularOpen(clock.instant())) {
                    // e.g. after an ExecutionEngine restart outside market hours: the windows refill from /bars and
                    // nothing trades meanwhile, so it is logged (LiveIncident) but not sent
                    log.info("Live data gap outside the regular session, not sent to Telegram: {}", incident.detail());
                    return;
                }
                sender.notifyThrottled(
                        "live-gap",
                        GAP_ALERT_EVERY,
                        "🕳 <b>Live data gap</b>\n" + detail + "\nSame alerts muted for " + GAP_ALERT_EVERY.toMinutes()
                                + " min.");
            }
            case STORE_FAILED ->
                sender.notifyThrottled(
                        "live-store",
                        STORE_ALERT_EVERY,
                        "💾 <b>Could not store live bars</b>\n" + detail + "\nSame alerts muted for "
                                + STORE_ALERT_EVERY.toMinutes() + " min.");
            case SLOW_SIGNALS -> sender.notify("⏱ <b>Signals are slow</b>\n" + detail);
            case COMMANDS_FAILING ->
                sender.notify("🚨 <b>Commands failing</b>\n" + detail + "\nSee " + code("/commands") + "; pause with "
                        + code("/autotrade off") + " if needed.");
            case REPAIR -> sender.notify("🧰 " + detail);
            case PAUSE -> sender.notify("⏸ " + detail);
            default -> {
                // STALE: ExecutionEngine's own bot already reports quiet streams
            }
        }
    }

    // ---- A6: Alpaca
    // --------------------------------------------------------------------------------------------------

    @EventListener
    public void on(AlpacaErrorEvent event) {
        counters.alpacaErrors.incrementAndGet();
        String kind = event.status() == 0 ? "unreachable" : "http-" + event.status();
        sender.notifyThrottled(
                "alpaca-" + kind,
                ALPACA_ALERT_EVERY,
                "📉 <b>Alpaca market data</b> " + (event.status() == 0 ? "unreachable" : "error HTTP " + event.status())
                        + ": "
                        + esc(event.message()) + "\nSignals and scans may be missing data. Same alerts muted for "
                        + ALPACA_ALERT_EVERY.toMinutes() + " min.");
    }

    // ---- A7: security
    // ------------------------------------------------------------------------------------------------

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMPLETION, fallbackExecution = true)
    public void on(SecurityEvent event) {
        if (event.kind() == SecurityKind.LOGIN_FAILED) {
            counters.failedLogins.incrementAndGet();
            int recent = recentFailures(event.username());
            if (recent >= FAILED_LOGIN_ALERT_AT) {
                sender.notifyThrottled(
                        "login-failed-" + event.username(),
                        FAILED_LOGIN_WINDOW,
                        "🛡 " + recent + " failed logins for " + bold(event.username()) + " in the last "
                                + FAILED_LOGIN_WINDOW.toMinutes() + " min (last: " + esc(event.detail()) + ").");
            }
            return;
        }
        String what =
                switch (event.kind()) {
                    case USER_CREATED -> "👤 User " + bold(event.username()) + " created (" + esc(event.detail()) + ")";
                    case USER_ENABLED -> "👤 User " + bold(event.username()) + " enabled";
                    case USER_DISABLED -> "🚷 User " + bold(event.username()) + " disabled";
                    case PASSWORD_RESET -> "🔑 Password of " + bold(event.username()) + " reset";
                    case PASSWORD_CHANGED -> "🔑 " + bold(event.username()) + " changed their password";
                    case TELEGRAM_LINKED -> "🔗 " + bold(event.username()) + " linked their Telegram account";
                    case TELEGRAM_UNLINKED -> "🔗 Telegram unlinked from " + bold(event.username());
                    default -> null;
                };
        if (what != null) {
            boolean self = event.actor() == null || event.actor().equals(event.username());
            sender.notify(what + (self ? "" : " by " + bold(event.actor())));
        }
    }

    /** Failures for {@code username} within the window, this one included. */
    int recentFailures(String username) {
        Instant now = clock.instant();
        Deque<Instant> times = failedLogins.computeIfAbsent(username, u -> new ArrayDeque<>());
        synchronized (times) {
            times.addLast(now);
            while (!times.isEmpty() && times.peekFirst().isBefore(now.minus(FAILED_LOGIN_WINDOW))) {
                times.removeFirst();
            }
            return times.size();
        }
    }

    // ---- A9: lifecycle
    // -----------------------------------------------------------------------------------------------

    @EventListener(ApplicationReadyEvent.class)
    public void started() {
        sender.notify("🚀 DecisionEngine started" + profiles());
    }

    @EventListener(ContextClosedEvent.class)
    public void stopping() {
        sender.notify("🛑 DecisionEngine shutting down" + profiles());
    }

    private String profiles() {
        String[] active = environment.getActiveProfiles();
        return active.length == 0 ? "" : " (" + esc(String.join(",", active)) + ")";
    }

    // ---- formatting ------------------------------------------------------------------------------------------------

    static String qty(double quantity) {
        return quantity == Math.rint(quantity) ? String.valueOf((long) quantity) : String.valueOf(quantity);
    }

    static String scope(int count) {
        return count == 0 ? "all" : String.valueOf(count);
    }

    static String pct(Double value) {
        return value == null ? "—" : String.format(Locale.ROOT, "%.2f%%", value);
    }

    static String num(Double value) {
        return value == null ? "—" : String.format(Locale.ROOT, "%.2f", value);
    }

    static String duration(long ms) {
        Duration elapsed = Duration.ofMillis(ms);
        return elapsed.toHours() > 0
                ? elapsed.toHours() + "h " + elapsed.toMinutesPart() + "m"
                : elapsed.toMinutes() > 0
                        ? elapsed.toMinutes() + "m " + elapsed.toSecondsPart() + "s"
                        : elapsed.toSeconds() + "s";
    }
}
