package com.quant.finance.decision.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.quant.finance.decision.auth.JwtService;
import com.quant.finance.decision.auth.UserLoggingFilter;
import com.quant.finance.decision.autotrade.TradeCommand;
import feign.FeignException;
import feign.Logger;
import feign.Request;
import feign.RequestInterceptor;
import feign.codec.ErrorDecoder;
import feign.error.AnnotationErrorDecoder;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.MDC;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.context.annotation.Bean;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * Every call DecisionEngine makes to ExecutionEngine: trade commands and IBKR market data (ExecutionEngine holds the
 * only IB gateway connection).
 */
@FeignClient(
        name = "execution-engine",
        url = "${application.execution-engine.url:}",
        configuration = ExecutionEngineClient.FeignConfiguration.class)
public interface ExecutionEngineClient {

    /**
     * Timeouts for the market-data calls: ExecutionEngine paces its IB requests, so a long history window or the first
     * read of a live stream (which backfills its lookback) can take minutes. Trade commands keep the default timeouts.
     */
    Request.Options MARKET_DATA_TIMEOUTS = new Request.Options(10, TimeUnit.SECONDS, 10, TimeUnit.MINUTES, true);

    @PostMapping(value = "/api/v1/trades/command", consumes = MediaType.APPLICATION_JSON_VALUE)
    String command(@RequestBody TradeCommand command);

    /** IB historical bars with from &lt;= time &lt; to (ISO-8601 instants); timeframe 1Min or 1Day. */
    @GetMapping("/api/v1/market-data/bars")
    MarketBars bars(
            @RequestParam("symbol") String symbol,
            @RequestParam("timeframe") String timeframe,
            @RequestParam("from") String from,
            @RequestParam("to") String to,
            Request.Options options);

    /**
     * Replaces the symbols ExecutionEngine streams at {@code timeframe} (1Min or 1Day); their closed bars arrive on
     * {@code /api/v1/market-data/stream}. The list lapses when no client is on the stream for a few minutes.
     */
    @PutMapping(value = "/api/v1/market-data/subscriptions/{timeframe}", consumes = MediaType.APPLICATION_JSON_VALUE)
    void replaceSubscriptions(@PathVariable("timeframe") String timeframe, @RequestBody SubscriptionRequest request);

    /** Cancels one subscribed IB stream and opens it again at once; 404 when it is not subscribed. */
    @PostMapping("/api/v1/market-data/subscriptions/{timeframe}/{symbol}/restart")
    Map<String, String> restartStream(
            @PathVariable("timeframe") String timeframe, @PathVariable("symbol") String symbol);

    /** Whether ExecutionEngine is up and connected to the IB gateway. */
    @GetMapping("/api/v1/engine/status")
    EngineStatus engineStatus(Request.Options options);

    /** Latest IB price per symbol (comma-separated); symbols without one are left out. */
    @GetMapping("/api/v1/market-data/prices")
    MarketPrices prices(@RequestParam("symbols") String symbols, Request.Options options);

    /**
     * A stock's sessions from IB (holidays and half-days included): {@code regular} is the regular session,
     * {@code extended} pre-market to after-hours, each listed from the one open now for the coming days.
     */
    @GetMapping("/api/v1/market-data/hours")
    MarketHours hours(@RequestParam("symbol") String symbol, Request.Options options);

    /** Times are ISO-8601 instants. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record MarketHours(String symbol, String timeZone, List<Session> regular, List<Session> extended) {}

    /** {@code start} inclusive, {@code end} exclusive. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record Session(String start, String end) {}

    /** Bars for one symbol, oldest first. */
    record MarketBars(String symbol, String timeframe, String source, List<MarketBar> bars) {}

    /** {@code time}: the bar's start, an ISO-8601 instant. */
    record MarketBar(String time, double open, double high, double low, double close, double volume) {}

    record MarketPrices(String source, Map<String, Double> prices) {}

    /** The symbols to stream at one timeframe. */
    record SubscriptionRequest(List<String> symbols) {}

    /** The part of ExecutionEngine's status DecisionEngine reads; {@code connected}: to the IB gateway. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record EngineStatus(boolean connected, String gatewayHost, Integer gatewayPort, boolean tradingBlocked) {}

    /** A status check should answer at once or not at all. */
    Request.Options STATUS_TIMEOUTS = new Request.Options(3, TimeUnit.SECONDS, 5, TimeUnit.SECONDS, true);

    /** ExecutionEngine's error, readable: its HTTP status and the {"message"} it answered with. */
    static String describe(FeignException exception) {
        String body = exception.contentUTF8();
        Matcher message = Pattern.compile("\"message\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"")
                .matcher(body == null ? "" : body);
        String reason = message.find() ? message.group(1) : exception.getMessage();
        return exception.status() <= 0
                ? "ExecutionEngine unreachable: " + reason
                : "ExecutionEngine answered " + exception.status() + ": " + reason;
    }

    class FeignConfiguration {
        @Bean
        Logger.Level feignLoggerLevel() {
            return Logger.Level.BASIC;
        }
        /**
         * Every call carries a fresh service token (same secret as user logins). When a user triggered the call, the
         * token names them, so ExecutionEngine's logs and orders show decision-engine/&lt;user&gt;.
         */
        @Bean
        RequestInterceptor executionEngineAuth(JwtService jwtService) {
            return template -> {
                String user = MDC.get(UserLoggingFilter.MDC_KEY);
                String actingUser = user == null || UserLoggingFilter.ANONYMOUS_USER.equals(user) ? null : user;
                template.header("Authorization", "Bearer " + jwtService.issueServiceToken(actingUser));
            };
        }

        @Bean
        public ErrorDecoder feignErrorDecoder() {
            return AnnotationErrorDecoder.builderFor(ExecutionEngineClient.class)
                    .build();
        }
    }
}
