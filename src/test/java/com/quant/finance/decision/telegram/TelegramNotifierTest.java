package com.quant.finance.decision.telegram;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.quant.finance.decision.autotrade.LiveIncident;
import com.quant.finance.decision.event.Events.AutoTradeCommandEvent;
import com.quant.finance.decision.event.Events.BacktestJobFinishedEvent;
import com.quant.finance.decision.event.Events.SecurityEvent;
import com.quant.finance.decision.event.Events.SecurityKind;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.Environment;

class TelegramNotifierTest {

    private final TelegramSender sender = mock(TelegramSender.class);
    private final MutableClock clock = new MutableClock(Instant.EPOCH);
    private final DailyCounters counters = new DailyCounters();
    private final TelegramNotifier notifier =
            new TelegramNotifier(sender, counters, clock, mock(Environment.class), event -> {}, new ButtonCommands());

    private static AutoTradeCommandEvent command(String status, boolean manual) {
        return new AutoTradeCommandEvent(
                "rsi_ma_cross", "AAPL", "MIN15", "BUY", 10, "LMT", 187.5, status, "ok <fine>", manual, "alice");
    }

    private static LiveIncident incident(LiveIncident.Kind kind, String symbol) {
        return new LiveIncident(kind, symbol, "detail <x>", Instant.EPOCH);
    }

    @Test
    void autoTradeCommandsGetButtonsToAcknowledgeChartAndPauseButManualForwardsDoNot() {
        notifier.on(command("SENT", false));
        notifier.on(command("SENT", true));

        verify(sender)
                .notify(
                        contains("Auto-trading"),
                        eq(List.of(
                                List.of(
                                        new TelegramApi.Button("✅ OK", CommandRouter.ACK),
                                        new TelegramApi.Button("📈 Chart", "run:chart AAPL rsi_ma_cross")),
                                List.of(
                                        new TelegramApi.Button("⏸ Strategy", "run:pause strategy rsi_ma_cross"),
                                        new TelegramApi.Button("⏸ AAPL", "run:pause symbol AAPL")))));
        verify(sender).notify(contains("Manual forward"), eq(List.of()));
    }

    @Test
    void aDataGapIsSentOnlyWhileTheMarketIsOpen() {
        com.quant.finance.decision.autotrade.MarketCalendar calendar =
                mock(com.quant.finance.decision.autotrade.MarketCalendar.class);
        org.springframework.test.util.ReflectionTestUtils.setField(notifier, "calendar", calendar);

        org.mockito.Mockito.when(calendar.regularOpen(any())).thenReturn(false); // after an evening restart
        notifier.on(incident(LiveIncident.Kind.RESET, null));
        notifier.on(incident(LiveIncident.Kind.GAP, "AAPL"));
        verify(sender, never()).notifyThrottled(eq("live-gap"), any(), anyString());

        org.mockito.Mockito.when(calendar.regularOpen(any())).thenReturn(true);
        notifier.on(incident(LiveIncident.Kind.RESET, null));
        verify(sender).notifyThrottled(eq("live-gap"), any(), contains("Live data gap"));
    }

    @Test
    void streamDownAndBackAreAlwaysSentWhileBehindAndGapsAreThrottled() {
        notifier.on(incident(LiveIncident.Kind.STREAM_DOWN, null));
        notifier.on(incident(LiveIncident.Kind.STREAM_UP, null));
        notifier.on(incident(LiveIncident.Kind.BEHIND, "AAPL"));
        notifier.on(incident(LiveIncident.Kind.RESET, null));
        notifier.on(incident(LiveIncident.Kind.STALE, "AAPL"));

        verify(sender).notify(contains("Live data stream down"), any());
        verify(sender).notify(contains("Live data stream back"));
        verify(sender).notifyThrottled(eq("live-behind"), any(), contains("/resubscribe AAPL"));
        verify(sender).notifyThrottled(eq("live-gap"), any(), contains("detail &lt;x&gt;"));
        verify(sender, never()).notifyThrottled(eq("live-stale"), any(), anyString());
    }

    @Test
    void anIgnoredCommandIsAnInfoNote() {
        assertThat(TelegramNotifier.commandMessage(command("IGNORED", false))).startsWith("ℹ️ Auto-trading");
    }

    @Test
    void commandMessageShowsSideSymbolStrategyAndEscapedReply() {
        String text = TelegramNotifier.commandMessage(command("SENT", false));

        assertThat(text)
                .startsWith("✅ Auto-trading: 🟢 BUY <b>AAPL</b> ×10 LMT @ 187.5000")
                .contains("<code>rsi_ma_cross</code> · MIN15")
                .endsWith("SENT: ok &lt;fine&gt;");
        assertThat(TelegramNotifier.commandMessage(command("SENT", true))).contains("Manual forward by <b>alice</b>");
    }

    @Test
    void failedCommandAlsoRaisesTheThrottledExecutionEngineAlert() {
        notifier.on(command("FAILED", false));

        verify(sender).notify(contains("❗"), argThat(rows -> rows.size() == 2));
        verify(sender)
                .notifyThrottled(
                        eq("execution-engine-down"),
                        eq(TelegramNotifier.EXECUTION_ENGINE_ALERT_EVERY),
                        contains("ExecutionEngine problem"));
    }

    @Test
    void skippedCommandsAreOneThrottledMessage() {
        notifier.on(command("SKIPPED", false));

        verify(sender, never()).notify(anyString());
        verify(sender).notifyThrottled(eq("autotrade-skipped"), any(Duration.class), contains("skipped"));
    }

    @Test
    void thirdFailedLoginWithinTheWindowAlerts() {
        SecurityEvent failed = new SecurityEvent(SecurityKind.LOGIN_FAILED, "admin", "anonymous", "wrong password");

        notifier.on(failed);
        notifier.on(failed);
        verify(sender, never()).notifyThrottled(anyString(), any(), anyString());

        notifier.on(failed);
        verify(sender).notifyThrottled(eq("login-failed-admin"), any(), contains("3 failed logins"));
        assertThat(counters.failedLogins).hasValue(3);
    }

    @Test
    void failedLoginsOutsideTheWindowDoNotAddUp() {
        SecurityEvent failed = new SecurityEvent(SecurityKind.LOGIN_FAILED, "admin", "anonymous", "wrong password");
        notifier.on(failed);
        notifier.on(failed);
        clock.advance(TelegramNotifier.FAILED_LOGIN_WINDOW.plusSeconds(1));
        notifier.on(failed);

        verify(sender, never()).notifyThrottled(anyString(), any(), anyString());
    }

    @Test
    void userChangesNameWhoDidIt() {
        notifier.on(new SecurityEvent(SecurityKind.USER_DISABLED, "bob", "alice", null));
        notifier.on(new SecurityEvent(SecurityKind.PASSWORD_CHANGED, "bob", "bob", null));

        verify(sender).notify("🚷 User <b>bob</b> disabled by <b>alice</b>");
        verify(sender).notify("🔑 <b>bob</b> changed their password");
    }

    @Test
    void jobMessageWithMetrics() {
        BacktestJobFinishedEvent event = new BacktestJobFinishedEvent(
                "id-1",
                "RUN",
                "rsi · universe",
                "COMPLETED",
                75_000,
                null,
                "alice",
                Map.of("totalReturnPct", 12.345, "sharpe", 1.5, "maxDrawdownPct", -8.0));

        notifier.on(event);

        verify(sender, times(1)).notify(contains("Return 12.35% · Sharpe 1.50 · Max DD -8.00%"));
        assertThat(TelegramNotifier.jobMessage(event)).contains("1m 15s").contains("started by alice");
        assertThat(counters.jobsCompleted).hasValue(1);
    }
}
