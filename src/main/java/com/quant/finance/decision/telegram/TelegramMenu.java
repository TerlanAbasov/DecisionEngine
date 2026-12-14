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
 * / ❌ question come as usual. Commands that need a strategy, watch or symbol get a list to pick from.
 *
 * <p>Callback data, all under {@value #PREFIX}: {@code home}, {@code c:CATEGORY}, {@code p:PICKER:PAGE} (a page of a
 * list) and {@code do:PICKER:KEY} (the picked item: turned into a command by {@link #command}). Strategies are picked
 * by their position in the name-sorted list, because names can be longer than Telegram's 64 bytes of callback data;
 * the confirmation question names the strategy before anything changes.
 */
@Component
@RequiredArgsConstructor
public class TelegramMenu {

    static final String PREFIX = "mn:";
    static final String HOME = PREFIX + "home";
    static final String CAT = PREFIX + "c:";
    static final String PAGE = PREFIX + "p:";
    static final String DO = PREFIX + "do:";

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
                        BotReply.command("⏸ Turn off", "autotrade off"))),
        SIGNALS(
                "📈 Signals",
                "Signals, scans and watches. To add a watch, type /watch STRATEGY [SYMBOL].",
                List.of(
                        BotReply.command("🆕 Latest signals", "signals"),
                        BotReply.command("🔍 Scan universe", "scan"),
                        BotReply.command("👀 Watches", "watches"),
                        new Button("✖️ Stop a watch", PAGE + "UNWATCH:0"))),
        STRATEGIES(
                "🧠 Strategies",
                "Which strategies are enabled.",
                List.of(
                        BotReply.command("📋 Enabled strategies", "strategies"),
                        new Button("🔀 Enable / disable", PAGE + "STRATEGY:0"))),
        BACKTESTS(
                "🧪 Backtests",
                "To run one, type /backtest STRATEGY [days].",
                List.of(BotReply.command("⏳ Running job", "job"), BotReply.command("⛔ Cancel job", "canceljob"))),
        UNIVERSE(
                "🌐 Universe",
                "The symbols every strategy scans. To add symbols, type /universe_add SYMBOL...",
                List.of(
                        BotReply.command("📋 Symbols", "universe"),
                        new Button("🔄 Refresh data", PAGE + "PULL:0"),
                        new Button("➖ Remove a symbol", PAGE + "REMOVE:0"))),
        ENGINE(
                "⚙️ Engine",
                "DecisionEngine's own service (ADMIN).",
                List.of(
                        BotReply.command("🚀 Deploy main", "deploy"),
                        BotReply.command("🔄 Restart", "restart"),
                        BotReply.command("⏹ Stop", "stop"))),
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

    /** A list to pick one item from; {@code perPage} items, {@code perRow} to a row. */
    enum Picker {
        STRATEGY("🔀 <b>Enable or disable which strategy?</b>\n✅ on · ⏸ off", Category.STRATEGIES, 10, 2),
        UNWATCH("✖️ <b>Stop which watch?</b>", Category.SIGNALS, 10, 1),
        PULL("🔄 <b>Refresh market data for which symbol?</b>", Category.UNIVERSE, 24, 3),
        REMOVE("➖ <b>Remove which symbol from the universe?</b>", Category.UNIVERSE, 24, 3);

        final String title;
        final Category back;
        final int perPage;
        final int perRow;

        Picker(String title, Category back, int perPage, int perRow) {
            this.title = title;
            this.back = back;
            this.perPage = perPage;
            this.perRow = perRow;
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
            if (parts.length != 2) {
                return Optional.empty();
            }
            Optional<Picker> picker = enumValue(Picker.class, parts[0]);
            return picker.map(p -> page(p, parse(parts[1])));
        }
        return Optional.empty();
    }

    /** The command (without its slash) a picked item stands for; empty when the item no longer exists. */
    Optional<String> command(String data) {
        String[] parts = data.substring(DO.length()).split(":", 2);
        if (parts.length != 2) {
            return Optional.empty();
        }
        String key = parts[1];
        return enumValue(Picker.class, parts[0]).flatMap(picker -> switch (picker) {
            case STRATEGY -> {
                List<StrategyDto> all = sortedStrategies();
                int index = parse(key);
                yield index >= 0 && index < all.size()
                        ? Optional.of("strategy " + all.get(index).name()
                                + (all.get(index).enabled() ? " off" : " on"))
                        : Optional.empty();
            }
            case UNWATCH ->
                watches.list().stream()
                        .filter(w -> String.valueOf(w.getId()).equals(key))
                        .findFirst()
                        .map(w -> "unwatch " + w.getStrategy() + (w.getSymbol() == null ? "" : " " + w.getSymbol()));
            case PULL -> universe.get().contains(key) ? Optional.of("pull " + key) : Optional.empty();
            case REMOVE -> universe.get().contains(key) ? Optional.of("universe_remove " + key) : Optional.empty();
        });
    }

    private static Screen category(Category category) {
        List<List<Button>> rows = new ArrayList<>(grid(category.buttons, 2));
        rows.add(List.of(new Button("⬅ Back", HOME)));
        return new Screen("<b>" + esc(category.label) + "</b>\n" + esc(category.about), rows);
    }

    private Screen page(Picker picker, int requested) {
        List<Item> items = items(picker);
        int pages = Math.max(1, (items.size() + picker.perPage - 1) / picker.perPage);
        int page = Math.min(Math.max(requested, 0), pages - 1);
        List<Button> buttons = items.stream()
                .skip((long) page * picker.perPage)
                .limit(picker.perPage)
                .map(item -> new Button(item.label(), DO + picker.name() + ":" + item.key()))
                .toList();
        List<List<Button>> rows = new ArrayList<>(grid(buttons, picker.perRow));
        List<Button> nav = new ArrayList<>();
        if (page > 0) {
            nav.add(new Button("◀ Prev", PAGE + picker.name() + ":" + (page - 1)));
        }
        if (page < pages - 1) {
            nav.add(new Button("Next ▶", PAGE + picker.name() + ":" + (page + 1)));
        }
        if (!nav.isEmpty()) {
            rows.add(nav);
        }
        rows.add(List.of(new Button("⬅ " + plain(picker.back.label), CAT + picker.back.name())));
        String html = items.isEmpty()
                ? empty(picker)
                : picker.title + (pages > 1 ? "\nPage " + (page + 1) + " of " + pages : "");
        return new Screen(html, rows);
    }

    private List<Item> items(Picker picker) {
        return switch (picker) {
            case STRATEGY -> {
                List<StrategyDto> all = sortedStrategies();
                List<Item> items = new ArrayList<>();
                for (int i = 0; i < all.size(); i++) {
                    items.add(new Item(
                            (all.get(i).enabled() ? "✅ " : "⏸ ") + all.get(i).name(), String.valueOf(i)));
                }
                yield items;
            }
            case UNWATCH ->
                watches.list().stream()
                        .map(w -> new Item(
                                w.getStrategy() + " · " + (w.getSymbol() == null ? "universe" : w.getSymbol()),
                                String.valueOf(w.getId())))
                        .toList();
            case PULL, REMOVE ->
                universe.get().stream().sorted().map(s -> new Item(s, s)).toList();
        };
    }

    private static String empty(Picker picker) {
        return switch (picker) {
            case STRATEGY -> "No strategies.";
            case UNWATCH -> "👀 Nothing is watched.";
            case PULL, REMOVE -> "🌐 The universe is empty.";
        };
    }

    private List<StrategyDto> sortedStrategies() {
        return strategies.list(false).stream()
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
