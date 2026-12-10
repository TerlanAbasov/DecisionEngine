package com.quant.finance.decision.telegram;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class HtmlTest {

    @Test
    void escapesTheThreeCharactersTelegramHtmlCaresAbout() {
        assertThat(Html.esc("a<b> & c_d*e")).isEqualTo("a&lt;b&gt; &amp; c_d*e");
        assertThat(Html.bold("x<y")).isEqualTo("<b>x&lt;y</b>");
        assertThat(Html.code(null)).isEqualTo("<code>null</code>");
    }

    @Test
    void plainDropsTagsAndUnescapes() {
        assertThat(Html.plain("<b>AAPL</b> &lt;5 &amp; up")).isEqualTo("AAPL <5 & up");
    }
}
