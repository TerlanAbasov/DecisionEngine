package com.quant.finance.decision.event;

import java.time.Instant;
import java.util.Map;

/**
 * Things that happened, published as Spring events for whoever wants to know (today: the Telegram notifier). Publishing one never changes what the
 * publisher does; listeners run after the transaction commits and must not throw.
 */
public final class Events {

    private Events() {}

    /** One command to ExecutionEngine and how it ended: SENT, REJECTED, FAILED or SKIPPED. {@code manual}: forwarded by hand, not by the job. */
    public record AutoTradeCommandEvent(
            String strategy,
            String symbol,
            String timeframe,
            String side,
            double quantity,
            String orderType,
            Double limitPrice,
            String status,
            String response,
            boolean manual,
            String actor) {}

    public record AutoTradeSwitchedEvent(boolean enabled, String actor) {}

    public record AutoTradeSettingsSavedEvent(
            double quantity,
            String orderType,
            String tif,
            int strategies,
            int symbols,
            int maxCommandsPerRun,
            String session,
            String actor) {}

    /**
     * The auto-trading window opened: commands go out until {@code closesAt}; {@code held} signals came while it was
     * closed and were not sent.
     */
    public record AutoTradeSessionOpenedEvent(String session, java.time.Instant closesAt, int held) {}

    /** The strategy plan was replaced: {@code strategies} active rows over {@code symbols} tickers, {@code pairs} strategy-ticker pairs. */
    public record StrategyPlanSavedEvent(int strategies, int symbols, int pairs, String actor) {}

    /** A background backtest ended; {@code metrics} are the single run's (empty for batch jobs). */
    public record BacktestJobFinishedEvent(
            String id,
            String kind,
            String title,
            String status,
            long elapsedMs,
            String error,
            String startedBy,
            Map<String, Double> metrics) {}

    /** Alpaca refused a call or could not be reached, after retries; {@code status} is 0 when there was no HTTP answer. */
    public record AlpacaErrorEvent(int status, String message) {}

    public enum SecurityKind {
        LOGIN_FAILED,
        USER_CREATED,
        USER_ENABLED,
        USER_DISABLED,
        PASSWORD_RESET,
        PASSWORD_CHANGED,
        TELEGRAM_LINKED,
        TELEGRAM_UNLINKED
    }

    /** {@code username}: the account concerned; {@code actor}: who did it. */
    public record SecurityEvent(SecurityKind kind, String username, String actor, String detail) {}

    /** A watched strategy turned LONG (BUY) or SHORT (SELL) on a bar that just completed. */
    public record SignalFlipEvent(
            String strategy, String symbol, String timeframe, String side, double close, Instant barOpen) {}
}
