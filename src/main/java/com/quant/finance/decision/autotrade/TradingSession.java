package com.quant.finance.decision.autotrade;

import java.time.LocalTime;

/**
 * When the auto-trading job may send commands, in New York time. Signals are still read around the clock; outside the
 * window they are recorded as SKIPPED and never sent later ("wait for a fresh signal": after the open only bars that
 * complete inside the window count).
 *
 * <ul>
 *   <li>{@code REGULAR}: the regular session from IB (09:30–16:00 on an ordinary day; holidays and half-days included).
 *   <li>{@code EXTENDED}: pre-market to after-hours (04:00–20:00). Outside regular hours commands carry
 *       {@code outsideRth}; ExecutionEngine sends those entries only for strategies that use limit orders, and IB stops
 *       do not trigger outside regular hours.
 *   <li>{@code CUSTOM}: {@code customStart}–{@code customEnd} on each trading day (within 04:00–20:00).
 *   <li>{@code ALWAYS}: no window (for crypto); ExecutionEngine still refuses stock entries while the market is closed.
 * </ul>
 *
 * {@code skipAfterOpenMinutes}: nothing goes out in the first minutes of the window (the opening auction's swings);
 * {@code noEntryBeforeCloseMinutes}: nor in its last minutes (a DAY order would expire unfilled or open a position
 * just before the close).
 */
public record TradingSession(
        Mode mode,
        LocalTime customStart,
        LocalTime customEnd,
        int skipAfterOpenMinutes,
        int noEntryBeforeCloseMinutes) {

    public enum Mode {
        REGULAR("Regular hours"),
        EXTENDED("Extended hours"),
        CUSTOM("Custom window"),
        ALWAYS("Always");

        public final String label;

        Mode(String label) {
            this.label = label;
        }
    }

    static final LocalTime EARLIEST = LocalTime.of(4, 0);
    static final LocalTime LATEST = LocalTime.of(20, 0);
    static final int MAX_BUFFER_MINUTES = 120;

    /** Regular hours, from 5 minutes after the open to 10 minutes before the close. */
    public static TradingSession defaults() {
        return new TradingSession(Mode.REGULAR, null, null, 5, 10);
    }

    /** This window checked, or an IllegalArgumentException naming the first problem. */
    TradingSession validated() {
        Mode m = mode == null ? Mode.REGULAR : mode;
        if (skipAfterOpenMinutes < 0 || skipAfterOpenMinutes > MAX_BUFFER_MINUTES) {
            throw new IllegalArgumentException(
                    "skipAfterOpenMinutes must be between 0 and " + MAX_BUFFER_MINUTES);
        }
        if (noEntryBeforeCloseMinutes < 0 || noEntryBeforeCloseMinutes > MAX_BUFFER_MINUTES) {
            throw new IllegalArgumentException(
                    "noEntryBeforeCloseMinutes must be between 0 and " + MAX_BUFFER_MINUTES);
        }
        if (m != Mode.CUSTOM) {
            return new TradingSession(m, null, null, skipAfterOpenMinutes, noEntryBeforeCloseMinutes);
        }
        if (customStart == null || customEnd == null) {
            throw new IllegalArgumentException("A custom window needs customStart and customEnd (New York time)");
        }
        if (customStart.isBefore(EARLIEST) || customEnd.isAfter(LATEST)) {
            throw new IllegalArgumentException("A custom window must lie within 04:00–20:00 New York time");
        }
        if (!customStart.isBefore(customEnd)) {
            throw new IllegalArgumentException("customStart must be before customEnd");
        }
        return this;
    }

    /** For messages: "Regular hours (+5 min after the open, −10 min before the close)". */
    public String describe() {
        if (mode == Mode.ALWAYS) {
            return mode.label;
        }
        String window = mode == Mode.CUSTOM ? mode.label + " " + customStart + "–" + customEnd + " ET" : mode.label;
        return window + " (+" + skipAfterOpenMinutes + " min after the open, −" + noEntryBeforeCloseMinutes
                + " min before the close)";
    }
}
