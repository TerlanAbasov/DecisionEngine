package com.quant.finance.decision.telegram;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;

class BotArgsTest {

    @Test
    void symbolsSplitOnSpacesAndCommasUppercasedWithoutRepeats() {
        assertThat(BotArgs.symbols(List.of("x", "aapl,msft", "AAPL", "brk.b"), 1))
                .containsExactly("AAPL", "MSFT", "BRK.B");
    }

    @Test
    void badSymbolsAndTooManyAreRefused() {
        assertThatThrownBy(() -> BotArgs.symbol("1ABC")).isInstanceOf(IllegalArgumentException.class);
        List<String> many =
                java.util.stream.IntStream.range(0, 21).mapToObj(i -> "S" + i).toList();
        assertThatThrownBy(() -> BotArgs.symbols(many, 0)).hasMessageContaining("At most 20");
    }

    @Test
    void intArgDefaultsAndBounds() {
        assertThat(BotArgs.intArg(null, 7, 1, 10, "n")).isEqualTo(7);
        assertThat(BotArgs.intArg("3", 7, 1, 10, "n")).isEqualTo(3);
        assertThatThrownBy(() -> BotArgs.intArg("11", 7, 1, 10, "n")).hasMessageContaining("between 1 and 10");
        assertThatThrownBy(() -> BotArgs.intArg("x", 7, 1, 10, "n")).hasMessageContaining("whole number");
    }

    @Test
    void onOff() {
        assertThat(BotArgs.onOff("ON", "u")).isTrue();
        assertThat(BotArgs.onOff("off", "u")).isFalse();
        assertThatThrownBy(() -> BotArgs.onOff(null, "/x on|off")).hasMessage("Usage: /x on|off");
    }
}
