package com.quant.finance.decision.telegram;

import java.util.function.Function;

/**
 * One bot command. {@code name} is what follows the slash (a-z, 0-9, _); {@code usage} is shown in /help; {@code needsLink}: only linked accounts
 * may use it; {@code menu}: listed in Telegram's command menu.
 */
public record BotCommandSpec(
        String name,
        String usage,
        String description,
        boolean needsLink,
        boolean menu,
        Function<BotRequest, BotReply> run) {

    public static BotCommandSpec of(String name, String usage, String description, Function<BotRequest, BotReply> run) {
        return new BotCommandSpec(name, usage, description, true, true, run);
    }
}
