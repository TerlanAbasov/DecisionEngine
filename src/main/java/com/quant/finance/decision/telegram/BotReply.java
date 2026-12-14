package com.quant.finance.decision.telegram;

import com.quant.finance.decision.telegram.TelegramApi.Button;
import java.util.List;
import java.util.function.Supplier;

/**
 * What the bot answers: plain HTML; a question with ✅ / ❌ buttons whose {@code action} runs (and returns the outcome HTML) only once
 * confirmed; or a menu whose {@code buttons} run other commands when pressed (see {@link CommandRouter#RUN}).
 */
public record BotReply(String html, String confirmDescription, Supplier<String> action, List<List<Button>> buttons) {

    public static BotReply text(String html) {
        return new BotReply(html, null, null, List.of());
    }

    /** Nothing more to send: the command already answered (a picture, say). */
    public static BotReply none() {
        return new BotReply(null, null, null, List.of());
    }

    /** Asks before running {@code action}; {@code description} names it in the question and in the audit log. */
    public static BotReply confirm(String description, Supplier<String> action) {
        return new BotReply("❓ " + Html.esc(description) + "?", description, action, List.of());
    }

    /** {@code html} with rows of buttons; a button made by {@link #command} runs that command as if it had been typed. */
    public static BotReply menu(String html, List<List<Button>> rows) {
        return new BotReply(html, null, null, rows.stream().map(List::copyOf).toList());
    }

    /** A menu button that runs {@code /command} for whoever presses it (with that user's link and role checks). */
    public static Button command(String text, String command) {
        return new Button(text, CommandRouter.RUN + command);
    }

    public boolean needsConfirmation() {
        return action != null;
    }
}
