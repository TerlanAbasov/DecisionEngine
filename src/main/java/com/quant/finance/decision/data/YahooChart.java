package com.quant.finance.decision.data;

import com.quant.finance.decision.config.ApplicationProperties;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Yahoo Finance's chart endpoint ({@code /v8/finance/chart/SYMBOL}): bars and the latest price, no API key. It is not
 * an official API: Yahoo may rate-limit or change it without notice, and its terms allow personal use. How far back
 * it goes depends on the bar size (1 minute: about 30 days; 5 to 30 minutes: 60 days; 1 hour: about 2 years; 1 day and
 * longer: all of it), so a request reaching further back is cut to what Yahoo has. Regular trading hours only. At most
 * {@code application.yahoo.max-concurrent-requests} calls run at once.
 */
@Component
@Slf4j
public class YahooChart {

    public static final String SOURCE = "yahoo";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final ZoneId NEW_YORK = ZoneId.of("America/New_York");
    private static final Duration STATUS_TTL = Duration.ofMinutes(1);

    /** A bar as Yahoo sent it; {@code time} is the bar's start (a day bar's: midnight in the exchange's zone). */
    public record Bar(Instant time, double open, double high, double low, double close, double volume) {}

    /** Whether Yahoo answered a small request just now; {@code message} says why not when it didn't. */
    public record YahooStatus(boolean available, String message, Instant checkedAt) {}

    /** An HTTP answer: Yahoo puts its error description in the body of a 404 too. */
    record Response(int status, String body) {}

    /** The HTTP call, replaced in tests. */
    interface Http {
        Response get(URI uri);
    }

    /** A bar size Yahoo offers: its interval code, how far back it goes and the longest span one request may cover. */
    enum Interval {
        M1("1m", Duration.ofDays(29), Duration.ofDays(7)),
        M5("5m", Duration.ofDays(59), Duration.ofDays(59)),
        M15("15m", Duration.ofDays(59), Duration.ofDays(59)),
        M30("30m", Duration.ofDays(59), Duration.ofDays(59)),
        H1("60m", Duration.ofDays(729), Duration.ofDays(729)),
        D1("1d", null, null),
        W1("1wk", null, null),
        MO1("1mo", null, null);

        final String code;
        /** How far back from now Yahoo serves this size; null: no limit. */
        final Duration history;
        /** The longest span one request may cover; null: no limit. */
        final Duration span;

        Interval(String code, Duration history, Duration span) {
            this.code = code;
            this.history = history;
            this.span = span;
        }

        boolean daily() {
            return history == null;
        }

        /** The Yahoo size for one of the app's timeframes ("1Min", "15Min", "1Hour", "1Day", ...). */
        static Interval of(String timeframe) {
            return switch (timeframe == null ? "" : timeframe) {
                case "1Min" -> M1;
                case "5Min" -> M5;
                case "15Min" -> M15;
                case "30Min" -> M30;
                case "1Hour", "60Min" -> H1;
                case "1Day" -> D1;
                case "1Week" -> W1;
                case "1Month" -> MO1;
                default ->
                    throw new IllegalStateException("Yahoo offers 1Min, 5Min, 15Min, 30Min, 1Hour, 1Day, 1Week and"
                            + " 1Month bars, not '" + timeframe + "'");
            };
        }
    }

    private final String baseUrl;
    private final Http http;
    private final Clock clock;
    private final Semaphore permits;
    private volatile YahooStatus status;

    @Autowired
    public YahooChart(ApplicationProperties properties, Clock clock) {
        this(properties, clock, restHttp(properties.getYahoo()));
    }

    YahooChart(ApplicationProperties properties, Clock clock, Http http) {
        ApplicationProperties.Yahoo yahoo = properties.getYahoo();
        this.baseUrl = yahoo.getBaseUrl().trim().replaceAll("/+$", "");
        this.http = http;
        this.clock = clock;
        this.permits = new Semaphore(Math.max(1, yahoo.getMaxConcurrentRequests()));
    }

    /**
     * The symbol's bars of {@code timeframe} from {@code from} to {@code to}, oldest first, in as many requests as the
     * size needs. {@code from} is moved up to the oldest bar Yahoo keeps. The newest bar may still be forming.
     */
    public List<Bar> bars(String symbol, String timeframe, Instant from, Instant to) {
        Interval interval = Interval.of(timeframe);
        Instant start = from;
        if (interval.history != null) {
            Instant oldest = clock.instant().minus(interval.history);
            if (start.isBefore(oldest)) {
                log.info(
                        "Yahoo: {} {} bars go back about {} days; asking from {} instead of {}",
                        symbol,
                        timeframe,
                        interval.history.toDays(),
                        oldest,
                        start);
                start = oldest;
            }
        }
        Map<Instant, Bar> byTime = new TreeMap<>();
        Instant windowStart = start;
        while (windowStart.isBefore(to)) {
            Instant windowEnd =
                    interval.span == null || windowStart.plus(interval.span).isAfter(to)
                            ? to
                            : windowStart.plus(interval.span);
            URI uri = UriComponentsBuilder.fromUriString(baseUrl)
                    .path("/v8/finance/chart/{symbol}")
                    .queryParam("period1", windowStart.getEpochSecond())
                    .queryParam("period2", windowEnd.getEpochSecond())
                    .queryParam("interval", interval.code)
                    .queryParam("includePrePost", "false")
                    .buildAndExpand(symbol)
                    .toUri();
            for (Bar bar : parseBars(symbol, call(symbol, uri), interval.daily())) {
                byTime.put(bar.time(), bar);
            }
            windowStart = windowEnd;
        }
        return new ArrayList<>(byTime.values());
    }

    /** The symbol's latest regular-market price; 0 when Yahoo has none. */
    public double price(String symbol) {
        URI uri = UriComponentsBuilder.fromUriString(baseUrl)
                .path("/v8/finance/chart/{symbol}")
                .queryParam("range", "1d")
                .queryParam("interval", "1d")
                .buildAndExpand(symbol)
                .toUri();
        return result(symbol, call(symbol, uri))
                .path("meta")
                .path("regularMarketPrice")
                .asDouble(0);
    }

    /** Whether Yahoo answers (one small request for SPY, remembered for a minute). */
    public YahooStatus status() {
        YahooStatus last = status;
        Instant now = clock.instant();
        if (last != null && last.checkedAt().plus(STATUS_TTL).isAfter(now)) {
            return last;
        }
        YahooStatus fresh;
        try {
            fresh = price("SPY") > 0
                    ? new YahooStatus(true, null, now)
                    : new YahooStatus(false, "Yahoo answered without a price for SPY", now);
        } catch (RuntimeException e) {
            fresh = new YahooStatus(false, e.getMessage(), now);
        }
        status = fresh;
        return fresh;
    }

    private String call(String symbol, URI uri) {
        boolean acquired;
        try {
            acquired = permits.tryAcquire(60, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting to call Yahoo for " + symbol, e);
        }
        if (!acquired) {
            throw new IllegalStateException("Yahoo for " + symbol + ": waited a minute for a free request slot");
        }
        Response response;
        try {
            response = http.get(uri);
        } catch (RuntimeException e) {
            throw new IllegalStateException("Yahoo for " + symbol + " failed: " + e.getMessage(), e);
        } finally {
            permits.release();
        }
        if (response.status() == 429) {
            throw new IllegalStateException("Yahoo rate-limited the request for " + symbol
                    + " (HTTP 429); fewer tickers or a longer scan interval help");
        }
        if (response.status() >= 400 && response.status() != 404) {
            throw new IllegalStateException("Yahoo for " + symbol + " answered HTTP " + response.status());
        }
        return response.body();
    }

    /** The chart's single result; throws with Yahoo's own description when it reports an error. */
    static JsonNode result(String symbol, String body) {
        JsonNode chart;
        try {
            chart = JSON.readTree(body == null ? "" : body).path("chart");
        } catch (RuntimeException e) {
            throw new IllegalStateException("Yahoo for " + symbol + " sent something that is not chart JSON", e);
        }
        JsonNode error = chart.path("error");
        if (!error.isMissingNode() && !error.isNull()) {
            throw new IllegalStateException("Yahoo for " + symbol + ": " + text(error.path("description"), "error"));
        }
        JsonNode result = chart.path("result").path(0);
        if (result.isMissingNode() || result.isNull()) {
            throw new IllegalStateException("Yahoo has no data for " + symbol);
        }
        return result;
    }

    /** The bars in a chart answer, skipping gaps (Yahoo sends nulls for them); day bars start at midnight. */
    static List<Bar> parseBars(String symbol, String body, boolean daily) {
        JsonNode result = result(symbol, body);
        ZoneId zone;
        try {
            zone = ZoneId.of(text(result.path("meta").path("exchangeTimezoneName"), NEW_YORK.getId()));
        } catch (RuntimeException e) {
            zone = NEW_YORK;
        }
        JsonNode times = result.path("timestamp");
        JsonNode quote = result.path("indicators").path("quote").path(0);
        List<Bar> out = new ArrayList<>(times.size());
        for (int i = 0; i < times.size(); i++) {
            JsonNode open = quote.path("open").path(i);
            JsonNode high = quote.path("high").path(i);
            JsonNode low = quote.path("low").path(i);
            JsonNode close = quote.path("close").path(i);
            if (!open.isNumber() || !high.isNumber() || !low.isNumber() || !close.isNumber()) {
                continue;
            }
            JsonNode volume = quote.path("volume").path(i);
            Instant time = Instant.ofEpochSecond(times.path(i).asLong());
            if (daily) {
                time = time.atZone(zone).toLocalDate().atStartOfDay(zone).toInstant();
            }
            out.add(new Bar(
                    time,
                    open.asDouble(),
                    high.asDouble(),
                    low.asDouble(),
                    close.asDouble(),
                    volume.isNumber() ? volume.asDouble() : 0));
        }
        return out;
    }

    private static String text(JsonNode node, String fallback) {
        return node != null && node.isString() && !node.asString().isBlank() ? node.asString() : fallback;
    }

    private static Http restHttp(ApplicationProperties.Yahoo yahoo) {
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build());
        factory.setReadTimeout(Duration.ofSeconds(Math.max(1, yahoo.getTimeoutSeconds())));
        RestClient client = RestClient.builder().requestFactory(factory).build();
        String userAgent = yahoo.getUserAgent();
        return uri -> client.get()
                .uri(uri)
                .header("User-Agent", userAgent)
                .header("Accept", "application/json")
                .exchange((request, response) -> {
                    try {
                        return new Response(
                                response.getStatusCode().value(),
                                new String(response.getBody().readAllBytes(), StandardCharsets.UTF_8));
                    } catch (IOException e) {
                        throw new IllegalStateException(e.getMessage(), e);
                    }
                });
    }
}
