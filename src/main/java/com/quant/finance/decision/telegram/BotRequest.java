package com.quant.finance.decision.telegram;

import com.quant.finance.decision.auth.Role;
import java.util.List;

/**
 * One command sent to the bot: {@code command} without the slash or @bot suffix, lower case; {@code username} / {@code role} are the linked
 * account's, null when the Telegram user is not linked.
 */
public record BotRequest(
        String command, List<String> args, String chatId, long telegramUserId, String username, Role role) {

    public boolean linked() {
        return username != null;
    }

    public String arg(int index) {
        return index < args.size() ? args.get(index) : null;
    }

    /** The argument at {@code index}, or IllegalArgumentException showing {@code usage}. */
    public String required(int index, String usage) {
        String value = arg(index);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Usage: " + usage);
        }
        return value;
    }

    /** Who did it, for notifications and logs: the linked username. */
    public String actor() {
        return username == null ? "telegram:" + telegramUserId : username;
    }
}
