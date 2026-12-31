package com.quant.finance.decision.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class DecisionParamTest {

    @Test
    void numbersAndDurationsAreCheckedAgainstTheirRange() {
        assertThat(DecisionParam.BACKTEST_THREADS.normalize(" 8 ")).isEqualTo("8");
        assertThat(DecisionParam.DATA_HISTORY_YEARS.normalize("2.50")).isEqualTo("2.5");
        assertThat(DecisionParam.AUTOTRADE_TICK_INTERVAL.normalize("90 s")).isEqualTo("90s");
        assertThat(DecisionParam.AUTOTRADE_TICK_INTERVAL.normalize("PT2M")).isEqualTo("2m");

        assertThatThrownBy(() -> DecisionParam.BACKTEST_THREADS.normalize("0"))
                .hasMessage("backtest.threads must be from 1 to 200, not 0");
        assertThatThrownBy(() -> DecisionParam.BACKTEST_THREADS.normalize("many"))
                .hasMessageContaining("must be a whole number");
        assertThatThrownBy(() -> DecisionParam.AUTOTRADE_TICK_INTERVAL.normalize("2s"))
                .hasMessageContaining("from 5s to 10m");
        assertThatThrownBy(() -> DecisionParam.AUTOTRADE_TICK_INTERVAL.normalize("5500ms"))
                .hasMessageContaining("whole seconds");
    }

    @Test
    void textValuesAreChecked() {
        assertThat(DecisionParam.ALPACA_FEED.normalize("SIP")).isEqualTo("sip");
        assertThatThrownBy(() -> DecisionParam.ALPACA_FEED.normalize("nasdaq"))
                .hasMessageContaining("iex, sip or delayed_sip");
        assertThat(DecisionParam.TELEGRAM_CHAT_ID.normalize("-1001234567890")).isEqualTo("-1001234567890");
        assertThat(DecisionParam.TELEGRAM_BOT_USERNAME.normalize("@QuantDecisionBot"))
                .isEqualTo("QuantDecisionBot");
        assertThatThrownBy(() -> DecisionParam.TELEGRAM_BOT_USERNAME.normalize("ab"))
                .hasMessageContaining("5 to 32");
        assertThat(DecisionParam.TELEGRAM_DAILY_SUMMARY_TIME.normalize("0  0 17 * * MON-FRI"))
                .isEqualTo("0 0 17 * * MON-FRI");
        assertThatThrownBy(() -> DecisionParam.TELEGRAM_DAILY_SUMMARY_TIME.normalize("17:00"))
                .hasMessageContaining("cron of six fields");
        assertThat(DecisionParam.TELEGRAM_DAILY_SUMMARY_ZONE.normalize("Asia/Baku"))
                .isEqualTo("Asia/Baku");
        assertThatThrownBy(() -> DecisionParam.TELEGRAM_DAILY_SUMMARY_ZONE.normalize("Baku"))
                .hasMessageContaining("time zone");
    }

    @Test
    void eachParameterReadsAndWritesItsSetting() {
        ApplicationProperties properties = new ApplicationProperties();
        DecisionParam.AUTOTRADE_TICK_INTERVAL.write(properties, "2m");
        DecisionParam.DATA_HISTORY_YEARS.write(properties, "3.5");
        DecisionParam.TELEGRAM_NOTIFICATIONS_ENABLED.write(properties, "false");

        assertThat(properties.getAutotrade().getTickSeconds()).isEqualTo(120);
        assertThat(properties.getDefaultHistoryYears()).isEqualTo(3.5);
        assertThat(properties.getTelegram().isNotificationsEnabled()).isFalse();
        assertThat(DecisionParam.AUTOTRADE_TICK_INTERVAL.read(properties)).isEqualTo("2m");
        for (DecisionParam param : DecisionParam.values()) {
            String value = param.read(new ApplicationProperties());
            if (!value.isEmpty()) {
                assertThat(param.normalize(value)).as(param.key()).isEqualTo(value);
            }
            assertThat(DecisionParam.byKey(param.key())).hasValue(param);
        }
    }
}
