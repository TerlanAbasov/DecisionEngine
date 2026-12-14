package com.quant.finance.decision.autotrade;

import com.quant.finance.decision.client.ExecutionEngineClient;
import feign.FeignException;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

/**
 * Hand repairs of the IBKR live data, for EngineUI and the bot: a top-up makes the symbol's next read fill its
 * windows from /bars (as after a gap); a resubscribe asks ExecutionEngine to restart the symbol's IB streams. Each
 * is logged with who asked and recorded as a {@link LiveIncident.Kind#REPAIR}.
 */
@Slf4j
@Service
public class LiveRepairs {

    private static final Pattern SYMBOL = Pattern.compile("[A-Z][A-Z0-9.\\-]{0,9}");

    private final IbkrLiveFeed feed;
    private final ExecutionEngineClient executionEngine;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    public LiveRepairs(
            IbkrLiveFeed feed, ExecutionEngineClient executionEngine, ApplicationEventPublisher events, Clock clock) {
        this.feed = feed;
        this.executionEngine = executionEngine;
        this.events = events;
        this.clock = clock;
    }

    /** Marks the symbol's windows for a top-up; IllegalArgumentException when nobody reads it from IBKR. */
    public String topUp(String rawSymbol, String actor) {
        String symbol = normalisedSymbol(rawSymbol);
        int windows = feed.forceTopUp(symbol);
        if (windows == 0) {
            throw new IllegalArgumentException(
                    symbol + " is not read from IBKR live data right now; nothing to top up");
        }
        String message = symbol + ": " + windows + " window(s) are filled from /bars on their next read";
        record(symbol, "Top-up by " + actor + ": " + message);
        return message;
    }

    /** Restarts the symbol's IB streams in ExecutionEngine; IllegalArgumentException when it is not streamed. */
    public String resubscribe(String rawSymbol, String actor) {
        String symbol = normalisedSymbol(rawSymbol);
        List<String> timeframes = feed.streamedTimeframes(symbol);
        if (timeframes.isEmpty()) {
            throw new IllegalArgumentException(symbol + " is not streamed from IBKR right now; nothing to restart");
        }
        List<String> done = new ArrayList<>();
        for (String timeframe : timeframes) {
            try {
                done.add(executionEngine.restartStream(timeframe, symbol).getOrDefault("message", timeframe));
            } catch (FeignException e) {
                throw new IllegalStateException(
                        "ExecutionEngine refused to restart " + symbol + " " + timeframe + ": "
                                + ExecutionEngineClient.describe(e),
                        e);
            }
        }
        feed.forceTopUp(symbol);
        String message = String.join(" ", done);
        record(symbol, "Resubscribe by " + actor + ": " + message);
        return message;
    }

    private void record(String symbol, String detail) {
        log.info("Live repairs: {}", detail);
        events.publishEvent(new LiveIncident(LiveIncident.Kind.REPAIR, symbol, detail, clock.instant()));
    }

    public static String normalisedSymbol(String raw) {
        String symbol = raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT);
        if (!SYMBOL.matcher(symbol).matches()) {
            throw new IllegalArgumentException("Invalid symbol: " + raw);
        }
        return symbol;
    }
}
