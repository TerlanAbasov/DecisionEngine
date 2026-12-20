package com.quant.finance.decision.telegram;

import static com.quant.finance.decision.telegram.Html.esc;

import com.quant.finance.decision.dto.Dtos.StrategyDto;
import com.quant.finance.decision.service.StrategyService;
import com.quant.finance.decision.service.UniverseService;
import com.quant.finance.decision.telegram.TelegramApi.Button;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * /menu: the bot's commands as buttons, in one message that changes in place (see {@link CommandRouter}). A command
 * button runs the command as if it had been typed ({@link BotReply#command}), so its answer, its ADMIN check and its ✅
 * / ❌ question come as usual. Commands that need a strategy, watch, symbol or period get lists to pick from: one list
 * (enable / disable, stop a watch, refresh or remove a symbol) or two (watch, forward: strategy then symbol; backtest:
 * strategy then period).
 *
 * <p>Callback data, all under {@value #PREFIX}: {@code home}, {@code c:CATEGORY}, {@code p:PICKER:PAGE[:STRATEGY]} (a
 * page of a list; the second list of two carries the strategy picked in the first) and {@code
 * do:PICKER:[STRATEGY:]KEY} (the picked item: turned into a command by {@link #command}, which checks it again).
 * Strategies are picked by their position in the name-sorted list, because names can be longer than Telegram's 64
 * bytes of callback data; the answer or confirmation question names the strategy.
 */
@Component
@RequiredArgsConstructor
public class TelegramMenu {

    static final String PREFIX = "mn:";
    static final String HOME = PREFIX + "home";
    static final String CAT = PREFIX + "c:";
    static final String PAGE = PREFIX + "p:";
    static final String DO = PREFIX + "do:";
    /** The key of "the whole universe" in the watch list. */
    static final String UNIVERSE_KEY = "*";
    /** Backtest periods offered, in days. */
    static final List<Integer> PERIODS = List.of(30, 90, 180, 365, 730);

    private final StrategyService strategies;
    private final SignalWatchService watches;
    private final UniverseService universe;

    /** What the menu message shows. */
    record Screen(String html, List<List<Button>> rows) {}

    /** Its picker buttons name the {@link Picker} as text: Picker refers back to Category, so neither may touch the other while loading. */
    enum Category {
        AUTO(
                "🤖 Auto-trading",
                "The job that sends strategy signals to ExecutionEngine.",
                List.of(
                        BotReply.command("📊 Status", "status"),
                        BotReply.command("📜 Recent commands", "commands"),
                        BotReply.command("▶ Turn on", "autotrade on"),
                        BotReply.command("⏸ Turn off", "autotrade off"),
                        new Button("📤 Forward a signal", PAGE + "FORWARD:0"))),
        LIVE(
                "📡 Live trading",
                "Live data, pauses, charts and repairs. Pausing asks you to confirm; refills, stream restarts and"
                        + " channel switches need ADMIN.",
                List.of(
                        BotReply.command("📡 Live status", "live"),
                        BotReply.command("⏸ Paused", "pauses"),
                        new Button("⏸ Pause a strategy", PAGE + "PAUSE_STRATEGY:0"),
                        new Button("⏸ Pause a symbol", PAGE + "PAUSE_SYMBOL:0"),
                        new Button("📈 Chart", PAGE + "CHART:0"),
                        new Button("🧰 Refill bars", PAGE + "TOPUP:0"),
                        new Button("🔄 Restart IB stream", PAGE + "RESUBSCRIBE:0"),
                        BotReply.command("🔀 Live data: IBKR", "channel ibkr"),
                        BotReply.command("🔀 Live data: Alpaca", "channel alpaca"),
                        BotReply.command("🔀 Live data: Yahoo", "channel yahoo"))),
        SIGNALS(
                "📈 Signals",
                "Signals, scans and watches.",
                List.of(
                        BotReply.command("🆕 Latest signals", "signals"),
                        BotReply.command("🔍 Scan universe", "scan"),
                        BotReply.command("👀 Watches", "watches"),
                        new Button("➕ Watch a strategy", PAGE + "WATCH:0"),
                        new Button("✖️ Stop a watch", PAGE + "UNWATCH:0"))),
        STRATEGIES(
                "🧠 Strategies",
                "Which strategies are enabled.",
                List.of(
                        BotReply.command("📋 Enabled strategies", "strategies"),
                        new Button("🔀 Enable / disable", PAGE + "STRATEGY:0"))),
        BACKTESTS(
                "🧪 Backtests",
                "Backtest a strategy on the universe.",
                List.of(
                        new Button("▶ Run a backtest", PAGE + "BACKTEST:0"),
                        BotReply.command("⏳ Running job", "job"),
                        BotReply.command("⛔ Cancel job", "canceljob"))),
        UNIVERSE(
                "🌐 Universe",
                "The symbols every strategy scans. To add symbols, type /universe_add SYMBOL...",
                List.of(
                        BotReply.command("📋 Symbols", "universe"),
                        new Button("🔄 Refresh data", PAGE + "PULL:0"),
                        new Button("➖ Remove a symbol", PAGE + "REMOVE:0"))),
        ENGINE(
                "⚙️ Engine",
                "DecisionEngine's own service, and EngineUI's deploy (ADMIN).",
                List.of(
                        BotReply.command("🚀 Deploy main", "deploy"),
                        BotReply.command("🔄 Restart", "restart"),
                        BotReply.command("⏹ Stop", "stop"),
                        BotReply.command("🖥 Deploy UI", "deployui"))),
        ACCOUNT("👤 Account", "Your link to EngineUI.", List.of(BotReply.command("🪪 Who am I", "whoami")));

        final String label;
        final String about;
        final List<Button> buttons;

        Category(String label, String about, List<Button> buttons) {
            this.label = label;
            this.about = about;
            this.buttons = buttons;
        }
    }

    /**
     * A list to pick one item from; {@code perPage} items, {@code perRow} to a row. A list with a {@code next} is the
     * first of two: picking a strategy opens {@code next}; a list with a {@code parent} is the second, and its title
     * names the strategy ({@code %s}).
     */
    enum Picker {
        STRATEGY("🔀 <b>Enable or disable which strategy?</b>\n✅ on · ⏸ off", Category.STRATEGIES, null, null, 10, 2),
        UNWATCH("✖️ <b>Stop which watch?</b>", Category.SIGNALS, null, null, 10, 1),
        PULL("🔄 <b>Refresh market data for which symbol?</b>", Category.UNIVERSE, null, null, 24, 3),
        REMOVE("➖ <b>Remove which symbol from the universe?</b>", Category.UNIVERSE, null, null, 24, 3),
        WATCH(
                "👀 <b>Watch which strategy?</b>\nYou get a message when its signal flips.",
                Category.SIGNALS,
                null,
                "WATCH_ON",
                10,
                2),
        WATCH_ON("👀 <b>Watch %s on…</b>", Category.SIGNALS, "WATCH", null, 24, 3),
        FORWARD("📤 <b>Forward which strategy's current signal?</b>", Category.AUTO, null, "FORWARD_ON", 10, 2),
        FORWARD_ON(
                "📤 <b>Forward %s's signal on which symbol?</b>\nYou confirm the order before it is sent.",
                Category.AUTO, "FORWARD", null, 24, 3),
        BACKTEST("🧪 <b>Backtest which strategy?</b>", Category.BACKTESTS, null, "BACKTEST_DAYS", 10, 2),
        BACKTEST_DAYS("🧪 <b>Backtest %s on the universe over…</b>", Category.BACKTESTS, "BACKTEST", null, 6, 3),
        PAUSE_STRATEGY(
                "⏸ <b>Pause which strategy?</b>\nAuto-trading skips it until it is resumed.",
                Category.LIVE,
                null,
                null,
                10,
                2),
        PAUSE_SYMBOL(
                "⏸ <b>Pause which symbol?</b>\nAuto-trading skips it until it is resumed.",
                Category.LIVE,
                null,
                null,
                24,
                3),
        CHART("📈 <b>Chart which symbol?</b>", Category.LIVE, null, null, 24, 3),
        TOPUP("🧰 <b>Refill which symbol's live bars from /bars?</b>", Category.LIVE, null, null, 24, 3),
        RESUBSCRIBE("🔄 <b>Restart which symbol's IB stream?</b>", Category.LIVE, null, null, 24, 3);

        final String title;
        final Category back;
        final String parent;
        final String next;
        final int perPage;
        final int perRow;

        Picker(String title, Category back, String parent, String next, int perPage, int perRow) {
            this.title = title;
            this.back = back;
            this.parent = parent;
            this.next = next;
            this.perPage = perPage;
            this.perRow = perRow;
        }

        /** Watch and forward only make sense for strategies that produce signals: the enabled ones. */
        boolean enabledStrategiesOnly() {
            return this == WATCH || this == WATCH_ON || this == FORWARD || this == FORWARD_ON || this == PAUSE_STRATEGY;
        }
    }

    /** One item of a picker: its button text and the key its callback carries. */
    private record Item(String label, String key) {}

    static boolean isMenuCallback(String data) {
        return data != null && data.startsWith(PREFIX);
    }

    static boolean isAction(String data) {
        return data.startsWith(DO);
    }

    Screen home() {
        List<Button> buttons = Arrays.stream(Category.values())
                .map(c -> new Button(c.label, CAT + c.name()))
                .toList();
        return new Screen(
                "🧭 <b>DecisionEngine</b>\nPick a section. Commands that change something ask you to confirm first.",
                grid(buttons, 2));
    }

    /** The screen a navigation button leads to; empty for data that is not one. */
    Optional<Screen> screen(String data) {
        if (HOME.equals(data)) {
            return Optional.of(home());
        }
        if (data.startsWith(CAT)) {
            return enumValue(Category.class, data.substring(CAT.length())).map(TelegramMenu::category);
        }
        if (data.startsWith(PAGE)) {
            String[] parts = data.substring(PAGE.length()).split(":");
            if (parts.length < 2 || parts.length > 3) {
                return Optional.empty();
            }
            Optional<Picker> picker = enumValue(Picker.class, parts[0]);
            if (picker.isEmpty() || (picker.get().parent != null) != (parts.length == 3)) {
                return Optional.empty();
            }
            return Optional.of(page(picker.get(), parse(parts[1]), parts.length == 3 ? parse(parts[2]) : null));
        }
        return Optional.empty();
    }

    /** The command (without its slash) a picked item stands for; empty when the item no longer exists. */
    Optional<String> command(String data) {
        String[] parts = data.substring(DO.length()).split(":", 2);
        if (parts.length != 2) {
            return Optional.empty();
        }
        Optional<Picker> found = enumValue(Picker.class, parts[0]).filter(p -> p.next == null);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        Picker picker = found.get();
        String key = parts[1];
        if (picker.parent != null) {
            String[] pair = key.split(":", 2);
            if (pair.length != 2) {
                return Optional.empty();
            }
            return strategyAt(picker, parse(pair[0])).flatMap(s -> secondStep(picker, s.name(), pair[1]));
        }
        return switch (picker) {
            case STRATEGY ->
                strategyAt(picker, parse(key)).map(s -> "strategy " + s.name() + (s.enabled() ? " off" : " on"));
            case UNWATCH ->
                watches.list().stream()
                        .filter(w -> String.valueOf(w.getId()).equals(key))
                        .findFirst()
                        .map(w -> "unwatch " + w.getStrategy() + (w.getSymbol() == null ? "" : " " + w.getSymbol()));
            case PULL -> inUniverse(key) ? Optional.of("pull " + key) : Optional.empty();
            case REMOVE -> inUniverse(key) ? Optional.of("universe_remove " + key) : Optional.empty();
            case PAUSE_STRATEGY -> strategyAt(picker, parse(key)).map(s -> "pause strategy " + s.name());
            case PAUSE_SYMBOL -> inUniverse(key) ? Optional.of("pause symbol " + key) : Optional.empty();
            case CHART -> inUniverse(key) ? Optional.of("chart " + key) : Optional.empty();
            case TOPUP -> inUniverse(key) ? Optional.of("topup " + key) : Optional.empty();
            case RESUBSCRIBE -> inUniverse(key) ? Optional.of("resubscribe " + key) : Optional.empty();
            default -> Optional.empty();
        };
    }

    /** The command for the second of two lists: {@code strategy} was picked first, {@code key} now. */
    private Optional<String> secondStep(Picker picker, String strategy, String key) {
        return switch (picker) {
            case WATCH_ON ->
                UNIVERSE_KEY.equals(key)
                        ? Optional.of("watch " + strategy)
                        : inUniverse(key) ? Optional.of("watch " + strategy + " " + key) : Optional.empty();
            case FORWARD_ON -> inUniverse(key) ? Optional.of("forward " + strategy + " " + key) : Optional.empty();
            case BACKTEST_DAYS ->
                PERIODS.contains(parse(key))
                        ? Optional.of("backtest " + strategy + " " + parse(key))
                        : Optional.empty();
            default -> Optional.empty();
        };
    }

    private static Screen category(Category category) {
        List<List<Button>> rows = new ArrayList<>(grid(category.buttons, 2));
        rows.add(List.of(new Button("⬅ Back", HOME)));
        return new Screen("<b>" + esc(category.label) + "</b>\n" + esc(category.about), rows);
    }

    /** A page of {@code picker}; {@code strategy} is the position picked in the first list, for a second list. */
    private Screen page(Picker picker, int requested, Integer strategy) {
        Button back = picker.parent != null
                ? new Button("⬅ Back", PAGE + picker.parent + ":0")
                : new Button("⬅ " + plain(picker.back.label), CAT + picker.back.name());
        String title = picker.title;
        if (picker.parent != null) {
            Optional<StrategyDto> picked = strategyAt(picker, strategy);
            if (picked.isEmpty()) {
                return new Screen("That strategy is no longer in the list. Pick it again.", List.of(List.of(back)));
            }
            title = String.format(picker.title, Html.code(picked.get().name()));
        }
        String context = strategy == null ? "" : ":" + strategy;
        List<Item> items = items(picker);
        int pages = Math.max(1, (items.size() + picker.perPage - 1) / picker.perPage);
        int page = Math.min(Math.max(requested, 0), pages - 1);
        List<Button> buttons = items.stream()
                .skip((long) page * picker.perPage)
                .limit(picker.perPage)
                .map(item -> new Button(item.label(), target(picker, strategy, item.key())))
                .toList();
        List<List<Button>> rows = new ArrayList<>(grid(buttons, picker.perRow));
        List<Button> nav = new ArrayList<>();
        if (page > 0) {
            nav.add(new Button("◀ Prev", PAGE + picker.name() + ":" + (page - 1) + context));
        }
        if (page < pages - 1) {
            nav.add(new Button("Next ▶", PAGE + picker.name() + ":" + (page + 1) + context));
        }
        if (!nav.isEmpty()) {
            rows.add(nav);
        }
        rows.add(List.of(back));
        String html =
                items.isEmpty() ? empty(picker) : title + (pages > 1 ? "\nPage " + (page + 1) + " of " + pages : "");
        return new Screen(html, rows);
    }

    /** Where an item's button leads: the second list, or the command. */
    private static String target(Picker picker, Integer strategy, String key) {
        if (picker.next != null) {
            return PAGE + picker.next + ":0:" + key;
        }
        return DO + picker.name() + ":" + (strategy == null ? "" : strategy + ":") + key;
    }

    private List<Item> items(Picker picker) {
        return switch (picker) {
            case STRATEGY, WATCH, FORWARD, BACKTEST, PAUSE_STRATEGY -> {
                List<StrategyDto> list = strategiesFor(picker);
                List<Item> items = new ArrayList<>();
                for (int i = 0; i < list.size(); i++) {
                    String mark = picker == Picker.STRATEGY ? (list.get(i).enabled() ? "✅ " : "⏸ ") : "";
                    items.add(new Item(mark + list.get(i).name(), String.valueOf(i)));
                }
                yield items;
            }
            case UNWATCH ->
                watches.list().stream()
                        .map(w -> new Item(
                                w.getStrategy() + " · " + (w.getSymbol() == null ? "universe" : w.getSymbol()),
                                String.valueOf(w.getId())))
                        .toList();
            case PULL, REMOVE, FORWARD_ON, PAUSE_SYMBOL, CHART, TOPUP, RESUBSCRIBE -> symbols();
            case WATCH_ON -> {
                List<Item> items = new ArrayList<>();
                items.add(new Item("🌐 Whole universe", UNIVERSE_KEY));
                items.addAll(symbols());
                yield items;
            }
            case BACKTEST_DAYS ->
                PERIODS.stream()
                        .map(days -> new Item(period(days), String.valueOf(days)))
                        .toList();
        };
    }

    private static String empty(Picker picker) {
        return switch (picker) {
            case STRATEGY, BACKTEST -> "No strategies.";
            case WATCH, FORWARD, PAUSE_STRATEGY -> "No enabled strategies. Enable one under 🧠 Strategies.";
            case UNWATCH -> "👀 Nothing is watched.";
            case PULL, REMOVE, FORWARD_ON, WATCH_ON, PAUSE_SYMBOL, CHART, TOPUP, RESUBSCRIBE ->
                "🌐 The universe is empty.";
            case BACKTEST_DAYS -> "No periods.";
        };
    }

    static String period(int days) {
        return switch (days) {
            case 365 -> "1 year";
            case 730 -> "2 years";
            default -> days + " days";
        };
    }

    private List<Item> symbols() {
        return universe.get().stream().sorted().map(s -> new Item(s, s)).toList();
    }

    private boolean inUniverse(String symbol) {
        return universe.get().contains(symbol);
    }

    private Optional<StrategyDto> strategyAt(Picker picker, Integer index) {
        List<StrategyDto> list = strategiesFor(picker);
        return index != null && index >= 0 && index < list.size() ? Optional.of(list.get(index)) : Optional.empty();
    }

    /** The strategies a picker lists, by name: all of them, or only the enabled ones. */
    private List<StrategyDto> strategiesFor(Picker picker) {
        return strategies.list(false).stream()
                .filter(s -> !picker.enabledStrategiesOnly() || s.enabled())
                .sorted(Comparator.comparing(StrategyDto::name))
                .toList();
    }

    private static List<List<Button>> grid(List<Button> buttons, int perRow) {
        List<List<Button>> rows = new ArrayList<>();
        for (int i = 0; i < buttons.size(); i += perRow) {
            rows.add(List.copyOf(buttons.subList(i, Math.min(i + perRow, buttons.size()))));
        }
        return rows;
    }

    /** A label without its leading emoji. */
    private static String plain(String label) {
        int space = label.indexOf(' ');
        return space > 0 ? label.substring(space + 1) : label;
    }

    private static int parse(String number) {
        try {
            return Integer.parseInt(number);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static <E extends Enum<E>> Optional<E> enumValue(Class<E> type, String name) {
        return Arrays.stream(type.getEnumConstants())
                .filter(e -> e.name().equals(name))
                .findFirst();
    }
}
