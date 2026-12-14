package com.quant.finance.decision.autotrade;

import com.quant.finance.decision.engine.Timeframe;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Objects;

/**
 * How long after its bar closed a command was sent: the delay live trading adds on top of the market. Only for
 * intraday frames, whose bars close at {@code barOpen + length}; daily and longer bars close with the session, so
 * no delay is given for them.
 */
public final class SignalDelay {
    private SignalDelay() {}

    /** Seconds from the bar's close to {@code sentAt}; null when it can't be said. */
    public static Double seconds(String timeframe, Instant barOpen, Instant sentAt) {
        if (timeframe == null || barOpen == null || sentAt == null) {
            return null;
        }
        Timeframe frame;
        try {
            frame = Timeframe.valueOf(timeframe);
        } catch (IllegalArgumentException e) {
            return null;
        }
        if (frame.seconds <= 0 || frame.seconds >= Duration.ofDays(1).toSeconds()) {
            return null;
        }
        return Duration.between(BarClock.closesAt(barOpen, frame), sentAt).toMillis() / 1000.0;
    }

    public static Double seconds(AutoTradeCommandEntity command) {
        return seconds(command.getTimeframe(), command.getBarOpen(), command.getCreatedAt());
    }

    /** The median of the commands' delays; null when none has one. */
    public static Double median(Collection<AutoTradeCommandEntity> commands) {
        List<Double> delays = commands.stream()
                .map(SignalDelay::seconds)
                .filter(Objects::nonNull)
                .sorted()
                .toList();
        if (delays.isEmpty()) {
            return null;
        }
        int middle = delays.size() / 2;
        return delays.size() % 2 == 1 ? delays.get(middle) : (delays.get(middle - 1) + delays.get(middle)) / 2;
    }
}
