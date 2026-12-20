package com.quant.finance.decision.telegram;

import com.quant.finance.decision.auth.AppUserEntity;
import com.quant.finance.decision.auth.Role;
import com.quant.finance.decision.auth.UserLoggingFilter;
import com.quant.finance.decision.config.ApplicationProperties;
import com.quant.finance.decision.telegram.TelegramApi.Button;
import jakarta.annotation.PreDestroy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.objects.CallbackQuery;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.message.Message;

/**
 * Turns what users send the bot into commands: finds the linked account, refuses what an unlinked user may not do, runs the command with the
 * username in the MDC, writes an AUDIT line, and handles the ✅ / ❌ buttons of commands that ask first. Updates are handled off the polling thread,
 * so a slow command (a scan) does not stop the bot from receiving.
 */
@Slf4j
@Component
public class CommandRouter {

    static final String NOT_LINKED =
            "🔒 Your Telegram account is not linked yet. In EngineUI open <b>Account → Telegram</b>, get a code and send "
                    + "<code>/link CODE</code> here.";

    /** Callback data of a menu button: the command to run, without the slash. */
    static final String RUN = "run:";
    /** Callback data of ✅ under a notification: takes its buttons away. */
    static final String ACK = "ack";

    private final Map<String, BotCommandSpec> commands = new LinkedHashMap<>();
    private final TelegramSender sender;
    private final Confirmations confirmations;
    private final TelegramLinkService links;
    private final ApplicationProperties properties;
    private final TelegramMenu menu;
    private final ButtonCommands buttons;
    private final ExecutorService handlers = Executors.newFixedThreadPool(2, runnable -> {
        Thread thread = new Thread(runnable, "telegram-cmd");
        thread.setDaemon(true);
        return thread;
    });

    public CommandRouter(
            List<BotCommandSet> sets,
            TelegramSender sender,
            Confirmations confirmations,
            TelegramLinkService links,
            ApplicationProperties properties,
            TelegramMenu menu,
            ButtonCommands buttons) {
        this.buttons = buttons;
        this.sender = sender;
        this.confirmations = confirmations;
        this.links = links;
        this.properties = properties;
        this.menu = menu;
        // registration order is the order of Telegram's command menu: /start and /menu head it
        register(new BotCommandSpec("start", "/start", "What this bot does", false, true, r -> start(r)));
        register(BotCommandSpec.of("menu", "/menu", "All commands as buttons", r -> {
            TelegramMenu.Screen home = menu.home();
            return BotReply.menu(home.html(), home.rows());
        }));
        register(new BotCommandSpec("help", "/help", "All commands", false, true, r -> BotReply.text(help(r))));
        for (BotCommandSet set : sets) {
            set.commands().forEach(this::register);
        }
    }

    private void register(BotCommandSpec spec) {
        if (commands.putIfAbsent(spec.name(), spec) != null) {
            throw new IllegalStateException("Two bot commands named /" + spec.name());
        }
    }

    /** Telegram's command menu: name -> description. */
    public Map<String, String> menu() {
        Map<String, String> menu = new LinkedHashMap<>();
        commands.values().stream().filter(BotCommandSpec::menu).forEach(c -> menu.put(c.name(), c.description()));
        return menu;
    }

    /** Entry point from the long-polling thread. */
    void onUpdate(Update update) {
        handlers.execute(() -> {
            try {
                if (update.hasCallbackQuery()) {
                    onCallback(update.getCallbackQuery());
                } else if (update.hasMessage() && update.getMessage().hasText()) {
                    Message message = update.getMessage();
                    Outgoing out = process(
                            String.valueOf(message.getChatId()),
                            message.getFrom() == null ? 0 : message.getFrom().getId(),
                            message.getText());
                    if (out != null) {
                        sender.send(out.chatId(), out.html(), out.buttons());
                    }
                }
            } catch (RuntimeException e) {
                log.error("Telegram: could not handle an update", e);
            }
        });
    }

    /** A reply to send: to {@code chatId}, with buttons when it asks for confirmation. */
    record Outgoing(String chatId, String html, List<List<Button>> buttons) {}

    /** What to answer {@code text} from {@code telegramUserId} in {@code chatId}; null when the bot should stay quiet. */
    Outgoing process(String chatId, long telegramUserId, String text) {
        BotRequest request = parse(chatId, telegramUserId, text);
        if (request == null) {
            return null;
        }
        BotCommandSpec spec = commands.get(request.command());
        String user = request.actor();
        MDC.put(UserLoggingFilter.MDC_KEY, user);
        try {
            if (spec == null) {
                return reply(chatId, "Unknown command /" + Html.esc(request.command()) + ". Send /help for the list.");
            }
            if (spec.needsLink() && !request.linked()) {
                log.warn("AUDIT user={} via=telegram /{} refused: not linked", user, spec.name());
                return reply(chatId, NOT_LINKED);
            }
            BotReply reply = run(spec, request);
            if (reply.needsConfirmation()) {
                String token = confirmations.request(
                        telegramUserId, request.username(), reply.confirmDescription(), withUser(user, spec, reply));
                log.info(
                        "AUDIT user={} via=telegram /{} {} -> waiting for confirmation",
                        user,
                        spec.name(),
                        request.args());
                return new Outgoing(
                        chatId,
                        reply.html(),
                        List.of(List.of(
                                new Button("✅ Confirm", Confirmations.CONFIRM + token),
                                new Button("❌ Cancel", Confirmations.CANCEL + token))));
            }
            log.info("AUDIT user={} via=telegram /{} {}", user, spec.name(), request.args());
            if (reply.html() == null) {
                return null; // the command answered by itself
            }
            return new Outgoing(chatId, reply.html(), reply.buttons());
        } finally {
            MDC.remove(UserLoggingFilter.MDC_KEY);
        }
    }

    private BotReply run(BotCommandSpec spec, BotRequest request) {
        try {
            return spec.run().apply(request);
        } catch (IllegalArgumentException | IllegalStateException | NoSuchElementException e) {
            return BotReply.text("⚠️ " + Html.esc(e.getMessage()));
        } catch (RuntimeException e) {
            log.error("Telegram: /{} failed", spec.name(), e);
            return BotReply.text("⚠️ /" + spec.name() + " failed: "
                    + Html.esc(e.getClass().getSimpleName() + ": " + e.getMessage()));
        }
    }

    /** The confirmed action, run with the user in the MDC and audited. */
    private java.util.function.Supplier<String> withUser(String user, BotCommandSpec spec, BotReply reply) {
        return () -> {
            MDC.put(UserLoggingFilter.MDC_KEY, user);
            try {
                String outcome = reply.action().get();
                log.info("AUDIT user={} via=telegram /{} confirmed: {}", user, spec.name(), reply.confirmDescription());
                return outcome;
            } catch (IllegalArgumentException | IllegalStateException | NoSuchElementException e) {
                log.info("AUDIT user={} via=telegram /{} confirmed, refused: {}", user, spec.name(), e.getMessage());
                return "⚠️ " + Html.esc(e.getMessage());
            } catch (RuntimeException e) {
                log.error("Telegram: /{} failed after confirmation", spec.name(), e);
                return "⚠️ Failed: " + Html.esc(e.getClass().getSimpleName() + ": " + e.getMessage());
            } finally {
                MDC.remove(UserLoggingFilter.MDC_KEY);
            }
        };
    }

    private void onCallback(CallbackQuery callback) {
        long from = callback.getFrom().getId();
        String data = String.valueOf(callback.getData());
        if (data.startsWith(RUN)) {
            runMenuButton(callback, from, data.substring(RUN.length()));
            return;
        }
        if (TelegramMenu.isMenuCallback(data)) {
            onMenu(callback, from, data);
            return;
        }
        if (ButtonCommands.isToken(data)) {
            Optional<String> command = buttons.command(data);
            if (command.isEmpty()) {
                sender.answerCallback(callback.getId(), "That button has expired. Send the command again.");
                return;
            }
            runMenuButton(callback, from, command.get());
            return;
        }
        if (ACK.equals(data)) {
            boolean linked = links.userFor(from).isPresent();
            sender.answerCallback(
                    callback.getId(), linked ? "👍 Noted" : "Link your Telegram account first: /link CODE");
            if (linked && callback.getMessage() != null) {
                sender.clearButtons(
                        String.valueOf(callback.getMessage().getChatId()),
                        callback.getMessage().getMessageId());
            }
            return;
        }
        Confirmations.Answer answer = confirmations.answer(String.valueOf(callback.getData()), from);
        if (answer == null) {
            return;
        }
        sender.answerCallback(callback.getId(), answer.toast());
        if (answer.html() != null && callback.getMessage() != null) {
            sender.edit(
                    String.valueOf(callback.getMessage().getChatId()),
                    callback.getMessage().getMessageId(),
                    answer.html());
        }
    }

    /** A menu button: runs its command as if {@code from} had typed it, and sends the answer (a confirmation for most) to the chat. */
    private void runMenuButton(CallbackQuery callback, long from, String command) {
        sender.answerCallback(callback.getId(), null);
        if (callback.getMessage() == null) {
            return;
        }
        String chatId = String.valueOf(callback.getMessage().getChatId());
        Outgoing out = process(chatId, from, "/" + command);
        if (out != null) {
            sender.send(out.chatId(), out.html(), out.buttons());
        }
    }

    /**
     * A /menu button: a navigation button changes the menu message in place; a picked item runs its command like a
     * typed one. Only linked accounts may browse the menu (its lists show strategies, watches and symbols).
     */
    private void onMenu(CallbackQuery callback, long from, String data) {
        if (callback.getMessage() == null) {
            sender.answerCallback(callback.getId(), null);
            return;
        }
        if (links.userFor(from).isEmpty()) {
            sender.answerCallback(callback.getId(), "Link your Telegram account first: /link CODE");
            return;
        }
        if (TelegramMenu.isAction(data)) {
            Optional<String> command = menu.command(data);
            if (command.isEmpty()) {
                sender.answerCallback(callback.getId(), "That item is gone. Open the list again.");
                return;
            }
            runMenuButton(callback, from, command.get());
            return;
        }
        sender.answerCallback(callback.getId(), null);
        menu.screen(data)
                .ifPresent(screen -> sender.edit(
                        String.valueOf(callback.getMessage().getChatId()),
                        callback.getMessage().getMessageId(),
                        screen.html(),
                        screen.rows()));
    }

    /** The command in {@code text}, or null: not a command, or addressed to another bot (/cmd@OtherBot in a group). */
    BotRequest parse(String chatId, long telegramUserId, String text) {
        if (text == null || !text.startsWith("/")) {
            return null;
        }
        List<String> parts = new ArrayList<>(Arrays.asList(text.trim().split("\\s+")));
        String head = parts.remove(0).substring(1);
        int at = head.indexOf('@');
        if (at >= 0) {
            String bot = head.substring(at + 1);
            String me = properties.getTelegram().getBotUsername();
            if (me != null && !me.isBlank() && !bot.equalsIgnoreCase(me.replace("@", ""))) {
                return null;
            }
            head = head.substring(0, at);
        }
        if (head.isEmpty()) {
            return null;
        }
        Optional<AppUserEntity> user = telegramUserId == 0 ? Optional.empty() : links.userFor(telegramUserId);
        String username = user.map(AppUserEntity::getUsername).orElse(null);
        Role role = user.map(AppUserEntity::getRole).orElse(null);
        return new BotRequest(
                head.toLowerCase(Locale.ROOT), List.copyOf(parts), chatId, telegramUserId, username, role);
    }

    private BotReply start(BotRequest request) {
        String intro =
                "👋 This is <b>DecisionEngine</b>'s bot: auto-trading status and switches, signals, scans, backtests and alerts.\n\n";
        if (!request.linked()) {
            return BotReply.text(intro + NOT_LINKED + "\n\nYour Telegram id: " + Html.code(request.telegramUserId()));
        }
        TelegramMenu.Screen home = menu.home();
        return BotReply.menu(
                intro + "Signed in as " + Html.bold(request.username()) + ". Tap a section below, or send /help for the"
                        + " typed commands.",
                home.rows());
    }

    private String help(BotRequest request) {
        StringBuilder out = new StringBuilder("<b>Commands</b>\n");
        for (BotCommandSpec spec : commands.values()) {
            if (spec.needsLink() && !request.linked()) {
                continue;
            }
            out.append(Html.code(spec.usage()))
                    .append(" — ")
                    .append(Html.esc(spec.description()))
                    .append('\n');
        }
        if (!request.linked()) {
            out.append('\n').append(NOT_LINKED);
        } else {
            out.append("\nCommands that change something ask you to confirm first.");
        }
        return out.toString();
    }

    private static Outgoing reply(String chatId, String html) {
        return new Outgoing(chatId, html, List.of());
    }

    @PreDestroy
    void shutdown() {
        handlers.shutdownNow();
    }
}
