package com.quant.finance.decision.telegram;

import static com.quant.finance.decision.telegram.Html.bold;
import static com.quant.finance.decision.telegram.Html.code;
import static com.quant.finance.decision.telegram.Html.esc;

import com.quant.finance.decision.auth.Role;
import com.quant.finance.decision.autotrade.AutoTradeCommandEntity;
import com.quant.finance.decision.autotrade.AutoTradeCommandRepository;
import com.quant.finance.decision.autotrade.AutoTradeConfigService;
import com.quant.finance.decision.autotrade.AutoTradeJob;
import com.quant.finance.decision.autotrade.AutoTradePauses;
import com.quant.finance.decision.autotrade.IbkrLiveFeed;
import com.quant.finance.decision.autotrade.LiveDataSource;
import com.quant.finance.decision.autotrade.LiveEventEntity;
import com.quant.finance.decision.autotrade.LiveEventLog;
import com.quant.finance.decision.autotrade.LiveRepairs;
import com.quant.finance.decision.autotrade.RunSummary;
import com.quant.finance.decision.autotrade.SignalDelay;
import com.quant.finance.decision.autotrade.SignalEvaluator;
import com.quant.finance.decision.config.ApplicationProperties;
import com.quant.finance.decision.data.MarketDataChannel;
import com.quant.finance.decision.data.MarketDataSettings;
import com.quant.finance.decision.data.MarketDataSettingsService;
import com.quant.finance.decision.engine.BarResampler;
import com.quant.finance.decision.engine.Timeframe;
import com.quant.finance.decision.service.StrategyService;
import com.quant.finance.decision.strategy.BarSeries;
import com.quant.finance.decision.strategy.TradingStrategy;
import com.quant.finance.decision.telegram.TelegramApi.Button;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Live trading from Telegram: /live (the feed, the last run, today's delays and alerts), /pause and /resume of one
 * strategy or symbol, /pauses, /chart, and the ADMIN repairs /topup, /resubscribe and /channel. Everything that
 * changes something asks ✅ / ❌ first.
 */
@Component
@RequiredArgsConstructor
public class LiveCommands implements BotCommandSet {

    static final int CHART_BARS = 120;
    private static final int MAX_LISTED = 8;
    private static final DateTimeFormatter TIME =
            DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ROOT).withZone(ZoneId.of("UTC"));

    private final IbkrLiveFeed feed;
    private final AutoTradeJob job;
    private final AutoTradeConfigService config;
    private final AutoTradePauses pauses;
    private final LiveRepairs repairs;
    private final LiveEventLog eventLog;
    private final MarketDataSettingsService marketData;
    private final LiveDataSource liveData;
    private final StrategyService strategies;
    private final AutoTradeCommandRepository commands;
    private final TelegramSender sender;
    private final ButtonCommands buttons;
    private final ApplicationProperties properties;
    private final Clock clock;

    @Override
    public List<BotCommandSpec> commands() {
        return List.of(
                BotCommandSpec.of("live", "/live", "Live trading: data feed, last run, delays, alerts", this::live),
                BotCommandSpec.of(
                        "pause",
                        "/pause strategy NAME | /pause symbol SYMBOL",
                        "Auto-trading skips one strategy or symbol",
                        this::pause),
                BotCommandSpec.of(
                        "resume",
                        "/resume strategy NAME | /resume symbol SYMBOL",
                        "Trade a paused strategy or symbol again",
                        this::resume),
                BotCommandSpec.of("pauses", "/pauses", "Paused strategies and symbols", this::pauses),
                BotCommandSpec.of("chart", "/chart SYMBOL [STRATEGY]", "Chart of recent live bars", this::chart),
                BotCommandSpec.of(
                        "topup", "/topup SYMBOL", "Refill a symbol's IBKR bars from /bars (ADMIN)", this::topUp),
                BotCommandSpec.of(
                        "resubscribe",
                        "/resubscribe SYMBOL",
                        "Restart a symbol's IB stream in ExecutionEngine (ADMIN)",
                        this::resubscribe),
                BotCommandSpec.of(
                        "channel",
                        "/channel ibkr|alpaca|yahoo",
                        "Live data channel for auto-trading (ADMIN)",
                        this::channel));
    }

    // ---------------------------------------------------------------- /live

    BotReply live(BotRequest request) {
        Instant now = clock.instant();
        boolean on = config.current().enabled();
        MarketDataChannel channel = marketData.current().liveChannel();
        StringBuilder out = new StringBuilder("📡 <b>Live trading</b>\n")
                .append("Auto-trading ")
                .append(on ? "<b>ON</b>" : "<b>OFF</b>")
                .append(" · live data ")
                .append(bold(channel.name()))
                .append('\n');

        if (channel == MarketDataChannel.IBKR) {
            IbkrLiveFeed.FeedStatus status = feed.status();
            if (!status.configured()) {
                out.append("Stream: ⚪ not configured, every check reads /bars\n");
            } else if (status.streaming()) {
                out.append("Stream: 🟢 delivering")
                        .append(status.lastActivity() == null ? "" : ", last heard " + ago(status.lastActivity(), now))
                        .append('\n');
            } else {
                out.append("Stream: 🔴 down")
                        .append(status.downSince() == null ? "" : " for " + ago(status.downSince(), now))
                        .append(", checks read /bars meanwhile\n");
            }
            List<IbkrLiveFeed.WindowStatus> windows = status.windows();
            List<String> behind = windows.stream()
                    .filter(IbkrLiveFeed.WindowStatus::behind)
                    .map(IbkrLiveFeed.WindowStatus::symbol)
                    .distinct()
                    .toList();
            long gaps = windows.stream().filter(IbkrLiveFeed.WindowStatus::gap).count();
            out.append("Windows: ").append(windows.size());
            if (!behind.isEmpty()) {
                out.append(" · ⚠️ behind: ").append(esc(listed(behind)));
            }
            if (gaps > 0) {
                out.append(" · ").append(gaps).append(" filling a gap");
            }
            out.append('\n');
        }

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
                    .append(" sent")
                    .append(
                            last.rejected() + last.failed() > 0
                                    ? ", ⚠️ " + (last.rejected() + last.failed()) + " refused/unanswered"
                                    : "")
                    .append('\n');
        }

        Instant startOfDay = startOfDay();
        List<AutoTradeCommandEntity> today = commands.findByCreatedAtGreaterThanEqual(startOfDay);
        List<AutoTradeCommandEntity> sent =
                today.stream().filter(c -> "SENT".equals(c.getStatus())).toList();
        Double median = SignalDelay.median(sent);
        out.append("Today: ")
                .append(today.size())
                .append(" command(s), ")
                .append(sent.size())
                .append(" sent");
        if (median != null) {
            out.append(" · median delay ").append(esc(String.format(Locale.ROOT, "%.1f s", median)));
        }
        out.append('\n');

        List<AutoTradePauses.Pause> paused = pauses.list();
        if (!paused.isEmpty()) {
            out.append("⏸ Paused: ")
                    .append(esc(listed(paused.stream()
                            .map(p -> p.kind().name().toLowerCase(Locale.ROOT) + " " + p.name())
                            .toList())))
                    .append('\n');
        }

        Map<String, Long> alerts = new TreeMap<>(eventLog.since(startOfDay).stream()
                .collect(Collectors.groupingBy(LiveEventEntity::getKind, Collectors.counting())));
        out.append("Alerts today: ")
                .append(
                        alerts.isEmpty()
                                ? "none"
                                : esc(alerts.entrySet().stream()
                                        .map(e -> e.getKey().toLowerCase(Locale.ROOT) + " " + e.getValue())
                                        .collect(Collectors.joining(", "))));
        return BotReply.menu(
                out.toString(),
                List.of(List.of(BotReply.command("🔄 Refresh", "live"), BotReply.command("⏸ Pauses", "pauses"))));
    }

    // ---------------------------------------------------------------- pauses

    private BotReply pause(BotRequest request) {
        AutoTradePauses.Kind kind = kind(request, "/pause strategy NAME | /pause symbol SYMBOL");
        String name = rest(request, "/pause strategy NAME | /pause symbol SYMBOL");
        String what = kind.name().toLowerCase(Locale.ROOT) + " " + name;
        return BotReply.confirm(
                "Pause " + what + " (auto-trading skips it until resumed; nothing already sent is undone)", () -> {
                    String stored = pauses.pause(kind, name, request.actor());
                    return "⏸ Paused " + kind.name().toLowerCase(Locale.ROOT) + " " + bold(stored) + ". Resume with "
                            + code("/resume " + kind.name().toLowerCase(Locale.ROOT) + " " + stored);
                });
    }

    private BotReply resume(BotRequest request) {
        AutoTradePauses.Kind kind = kind(request, "/resume strategy NAME | /resume symbol SYMBOL");
        String name = rest(request, "/resume strategy NAME | /resume symbol SYMBOL");
        boolean resumed = pauses.resume(kind, name, request.actor());
        return BotReply.text(
                resumed
                        ? "▶️ Resumed " + kind.name().toLowerCase(Locale.ROOT) + " " + bold(name) + "."
                        : esc(name) + " was not paused.");
    }

    private BotReply pauses(BotRequest request) {
        List<AutoTradePauses.Pause> paused = pauses.list();
        if (paused.isEmpty()) {
            return BotReply.text("Nothing is paused. Pause from a signal message or with "
                    + code("/pause strategy NAME") + " / " + code("/pause symbol SYMBOL") + ".");
        }
        StringBuilder out = new StringBuilder("⏸ <b>Paused</b> (auto-trading skips these)\n");
        List<List<Button>> rows = new ArrayList<>();
        for (AutoTradePauses.Pause pause : paused) {
            String kind = pause.kind().name().toLowerCase(Locale.ROOT);
            out.append("• ")
                    .append(esc(kind))
                    .append(' ')
                    .append(bold(pause.name()))
                    .append(pause.pausedBy() == null ? "" : " by " + esc(pause.pausedBy()))
                    .append('\n');
            rows.add(List.of(buttons.button("▶️ Resume " + pause.name(), "resume " + kind + " " + pause.name())));
        }
        return BotReply.menu(out.toString(), rows);
    }

    private static AutoTradePauses.Kind kind(BotRequest request, String usage) {
        String kind = request.required(0, usage).toLowerCase(Locale.ROOT);
        return switch (kind) {
            case "strategy" -> AutoTradePauses.Kind.STRATEGY;
            case "symbol" -> AutoTradePauses.Kind.SYMBOL;
            default -> throw new IllegalArgumentException("Usage: " + usage);
        };
    }

    /** Arguments after the first, joined: strategy names may have spaces. */
    private static String rest(BotRequest request, String usage) {
        request.required(1, usage);
        return String.join(" ", request.args().subList(1, request.args().size()));
    }

    // ---------------------------------------------------------------- chart

    private BotReply chart(BotRequest request) {
        String symbol = LiveRepairs.normalisedSymbol(request.required(0, "/chart SYMBOL [STRATEGY]"));
        String name = request.args().size() > 1
                ? String.join(" ", request.args().subList(1, request.args().size()))
                : null;
        TradingStrategy strategy = null;
        Timeframe frame = Timeframe.M15;
        if (name != null) {
            if (!strategies.isStrategy(name)) {
                throw new IllegalArgumentException("Unknown strategy: " + name);
            }
            strategy = strategies.getStrategy(name);
            frame = SignalEvaluator.liveFrame(strategies.recommendedTimeframe(name));
        }
        BarSeries base = liveData.bars(
                symbol, SignalEvaluator.baseFor(frame), SignalEvaluator.lookbackDays(frame, CHART_BARS * 2));
        BarSeries bars = BarResampler.resample(base, frame);
        if (bars == null || bars.size() < 2) {
            throw new IllegalStateException("No recent bars for " + symbol);
        }
        int from = Math.max(0, bars.size() - CHART_BARS);
        Instant[] times = Arrays.copyOfRange(bars.date, from, bars.size());
        double[] closes = Arrays.copyOfRange(bars.close, from, bars.size());
        List<ChartImage.Marker> markers = new ArrayList<>();
        String position = "";
        if (strategy != null) {
            Map<String, Double> params = strategies.getParams(strategy.name());
            double[] signal = strategy.generateSignals(bars, params.isEmpty() ? null : params);
            double previous = from > 0 ? Math.signum(zero(signal[from - 1])) : 0;
            for (int i = from; i < bars.size(); i++) {
                double current = Math.signum(zero(signal[i]));
                if (current != previous) {
                    markers.add(new ChartImage.Marker(i - from, current > 0 ? "BUY" : current < 0 ? "SELL" : "EXIT"));
                }
                previous = current;
            }
            position = previous > 0 ? " · now LONG" : previous < 0 ? " · now SHORT" : " · now flat";
        }
        String title = symbol + " · " + frame.label + (strategy == null ? "" : " · " + strategy.name());
        byte[] png = ChartImage.render(title, times, closes, markers);
        List<List<Button>> rows = new ArrayList<>();
        rows.add(List.of(
                buttons.button("🔄 Refresh", "chart " + symbol + (strategy == null ? "" : " " + strategy.name()))));
        sender.sendPhoto(
                request.chatId(),
                png,
                "📈 " + bold(symbol) + " · " + esc(frame.label)
                        + (strategy == null ? "" : " · " + code(strategy.name()))
                        + esc(position)
                        + "\nLast " + closes.length + " bars from the live channel ("
                        + esc(marketData.current().liveChannel().name()) + ")",
                rows);
        return BotReply.none();
    }

    private static double zero(double value) {
        return Double.isNaN(value) ? 0 : value;
    }

    // ---------------------------------------------------------------- repairs (ADMIN)

    private BotReply topUp(BotRequest request) {
        requireAdmin(request, "refill live bars");
        String symbol = LiveRepairs.normalisedSymbol(request.required(0, "/topup SYMBOL"));
        return BotReply.confirm(
                "Refill " + symbol + "'s IBKR live bars from ExecutionEngine's /bars on its next check",
                () -> "🧰 " + esc(repairs.topUp(symbol, request.actor())));
    }

    private BotReply resubscribe(BotRequest request) {
        requireAdmin(request, "restart IB streams");
        String symbol = LiveRepairs.normalisedSymbol(request.required(0, "/resubscribe SYMBOL"));
        return BotReply.confirm(
                "Restart " + symbol + "'s IB stream in ExecutionEngine (its bars are refilled from /bars)",
                () -> "🔄 " + esc(repairs.resubscribe(symbol, request.actor())));
    }

    private BotReply channel(BotRequest request) {
        requireAdmin(request, "switch the live data channel");
        String wanted = request.required(0, "/channel ibkr|alpaca|yahoo").toUpperCase(Locale.ROOT);
        MarketDataChannel channel;
        try {
            channel = MarketDataChannel.valueOf(wanted);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Usage: /channel ibkr|alpaca|yahoo");
        }
        MarketDataSettings current = marketData.current();
        if (current.liveChannel() == channel) {
            return BotReply.text("Live trading already reads " + bold(channel.name()) + ".");
        }
        return BotReply.confirm(
                "Switch auto-trading's live data from " + current.liveChannel() + " to " + channel
                        + " (the next checks compute signals from it)",
                () -> {
                    marketData.update(marketData.current().backtestChannel(), channel);
                    return "🔀 Live trading now reads " + bold(channel.name()) + ".";
                });
    }

    private static void requireAdmin(BotRequest request, String what) {
        if (request.role() != Role.ADMIN) {
            throw new IllegalStateException("Only an ADMIN account can " + what + ".");
        }
    }

    // ---------------------------------------------------------------- helpers

    private Instant startOfDay() {
        ZoneId zone = ZoneId.of(properties.getTelegram().getDailySummaryZone());
        return LocalDate.now(clock.withZone(zone)).atStartOfDay(zone).toInstant();
    }

    static String ago(Instant at, Instant now) {
        long seconds = Math.max(0, Duration.between(at, now).toSeconds());
        if (seconds < 120) {
            return seconds + " s ago";
        }
        if (seconds < 7200) {
            return seconds / 60 + " min";
        }
        return seconds / 3600 + " h";
    }

    private static String listed(List<String> items) {
        return items.size() <= MAX_LISTED
                ? String.join(", ", items)
                : String.join(", ", items.subList(0, MAX_LISTED)) + " +" + (items.size() - MAX_LISTED);
    }
}
