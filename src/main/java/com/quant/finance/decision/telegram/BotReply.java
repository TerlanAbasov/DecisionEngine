package com.quant.finance.decision.telegram;

import java.util.function.Supplier;

/**
 * What the bot answers: plain HTML, or a question with ✅ / ❌ buttons whose {@code action} runs (and returns the outcome HTML) only once confirmed.
 */
public record BotReply(String html, String confirmDescription, Supplier<String> action) {

    public static BotReply text(String html) {
        return new BotReply(html, null, null);
    }

    /** Asks before running {@code action}; {@code description} names it in the question and in the audit log. */
    public static BotReply confirm(String description, Supplier<String> action) {
        return new BotReply("❓ " + Html.esc(description) + "?", description, action);
    }

    public boolean needsConfirmation() {
        return action != null;
    }
}
