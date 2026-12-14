package com.quant.finance.decision.autotrade;

import java.time.Instant;

/**
 * Something about live trading's data or commands that an operator may want to know: recorded in live_event (see
 * {@link LiveEventLog}) and, for the kinds that need attention, sent to Telegram. {@code symbol} is null when it is
 * about the whole feed.
 */
public record LiveIncident(Kind kind, String symbol, String detail, Instant at) {

    public enum Kind {
        /** ExecutionEngine's stream has been down long enough to matter while auto-trading is on. */
        STREAM_DOWN,
        /** ...and is back. */
        STREAM_UP,
        /** A 1-minute window stopped getting bars in regular hours although the stream is up. */
        BEHIND,
        /** Events were lost; windows are filled from /bars. */
        GAP,
        /** ExecutionEngine could not replay missed events. */
        RESET,
        /** ExecutionEngine restarted a quiet IB stream. */
        STALE,
        /** A price_bar write failed (it is retried with the next bar). */
        STORE_FAILED,
        /** Bar close to command sent took too long. */
        SLOW_SIGNALS,
        /** Several commands were refused or got no answer. */
        COMMANDS_FAILING,
        /** Someone forced a top-up or a resubscribe. */
        REPAIR,
        /** Someone paused or resumed a strategy or symbol. */
        PAUSE
    }
}
