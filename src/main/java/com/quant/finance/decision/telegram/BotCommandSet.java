package com.quant.finance.decision.telegram;

import java.util.List;

/** A group of bot commands; every bean of this type is picked up by {@link CommandRouter}. */
public interface BotCommandSet {

    List<BotCommandSpec> commands();
}
