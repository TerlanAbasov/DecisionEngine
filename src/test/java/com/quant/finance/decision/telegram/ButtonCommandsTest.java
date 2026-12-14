package com.quant.finance.decision.telegram;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ButtonCommandsTest {

    private final ButtonCommands buttons = new ButtonCommands();

    @Test
    void aShortCommandIsCarriedInTheButtonItself() {
        assertThat(buttons.button("⏸", "pause symbol AAPL").data()).isEqualTo("run:pause symbol AAPL");
    }

    @Test
    void aLongCommandGetsATokenThatLeadsBackToIt() {
        String command = "pause strategy " + "very_long_strategy_name_".repeat(4);

        TelegramApi.Button button = buttons.button("⏸", command);

        assertThat(button.data()).startsWith(ButtonCommands.PREFIX).hasSizeLessThanOrEqualTo(64);
        assertThat(ButtonCommands.isToken(button.data())).isTrue();
        assertThat(buttons.command(button.data())).contains(command);
        assertThat(buttons.command(ButtonCommands.PREFIX + "unknown")).isEmpty();
    }
}
