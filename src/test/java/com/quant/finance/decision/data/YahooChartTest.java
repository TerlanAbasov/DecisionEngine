package com.quant.finance.decision.data;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.quant.finance.decision.config.ApplicationProperties;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.springframework.web.util.UriComponentsBuilder;

class YahooChartTest {

    private static final Instant NOW = Instant.parse("2026-12-18T15:00:00Z");

    /** A chart answer with bars at the given epoch seconds; a null close leaves a gap. */
    private static String chart(long[] times, Double[] closes) {
        StringBuilder ts = new StringBuilder();
        StringBuilder close = new StringBuilder();
        StringBuilder other = new StringBuilder();
        for (int i = 0; i < times.length; i++) {
            String sep = i == 0 ? "" : ",";
            ts.append(sep).append(times[i]);
            close.append(sep).append(closes[i]);
            other.append(sep).append(closes[i] == null ? "null" : "10.0");
        }
        return "{\"chart\":{\"result\":[{\"meta\":{\"regularMarketPrice\":12.5,\"exchangeTimezoneName\":\"America/New_York\"},"
                + "\"timestamp\":[" + ts + "],\"indicators\":{\"quote\":[{\"open\":[" + other + "],\"high\":[" + other
                + "],\"low\":[" + other + "],\"close\":[" + close + "],\"volume\":[" + other
                + "]}]}}],\"error\":null}}";
    }

    private static YahooChart yahoo(Function<URI, YahooChart.Response> answer, List<URI> calls) {
        return new YahooChart(new ApplicationProperties(), Clock.fixed(NOW, ZoneOffset.UTC), uri -> {
            calls.add(uri);
            return answer.apply(uri);
        });
    }

    private static long param(URI uri, String name) {
        return Long.parseLong(
                UriComponentsBuilder.fromUri(uri).build().getQueryParams().getFirst(name));
    }

    @Test
    void barsSkipGapsAndKeepTheirStartTime() {
        long first = Instant.parse("2026-12-18T14:30:00Z").getEpochSecond();
        List<YahooChart.Bar> bars = YahooChart.parseBars(
                "AAPL", chart(new long[] {first, first + 60, first + 120}, new Double[] {11.0, null, 12.0}), false);

        assertThat(bars)
                .extracting(YahooChart.Bar::time)
                .containsExactly(Instant.ofEpochSecond(first), Instant.ofEpochSecond(first + 120));
        assertThat(bars.get(1).close()).isEqualTo(12.0);
        assertThat(bars.get(1).volume()).isEqualTo(10.0);
    }

    @Test
    void dayBarsStartAtMidnightInTheExchangesZone() {
        long open = Instant.parse("2026-12-17T14:30:00Z").getEpochSecond(); // 09:30 New York
        List<YahooChart.Bar> bars = YahooChart.parseBars("AAPL", chart(new long[] {open}, new Double[] {11.0}), true);

        assertThat(bars.get(0).time()).isEqualTo(Instant.parse("2026-12-17T05:00:00Z")); // midnight, EST
    }

    @Test
    void yahoosOwnErrorDescriptionIsPassedOn() {
        String body = "{\"chart\":{\"result\":null,\"error\":{\"code\":\"Not Found\","
                + "\"description\":\"No data found, symbol may be delisted\"}}}";
        YahooChart yahoo = yahoo(uri -> new YahooChart.Response(404, body), new ArrayList<>());

        assertThatThrownBy(() -> yahoo.price("NOPE"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("NOPE")
                .hasMessageContaining("symbol may be delisted");
    }

    @Test
    void rateLimitingSaysSo() {
        YahooChart yahoo = yahoo(uri -> new YahooChart.Response(429, "Too Many Requests"), new ArrayList<>());

        assertThatThrownBy(() -> yahoo.price("AAPL")).hasMessageContaining("rate-limited");
    }

    @Test
    void oneMinuteBarsAreAskedForInWeekWindowsAndOnlyAsFarBackAsYahooKeeps() {
        List<URI> calls = new ArrayList<>();
        long bar = NOW.minus(Duration.ofMinutes(5)).getEpochSecond();
        YahooChart yahoo =
                yahoo(uri -> new YahooChart.Response(200, chart(new long[] {bar}, new Double[] {11.0})), calls);

        List<YahooChart.Bar> bars = yahoo.bars("AAPL", "1Min", NOW.minus(Duration.ofDays(90)), NOW);

        assertThat(bars).hasSize(1); // the same bar in every window is kept once
        assertThat(calls).hasSize(5); // 29 days in 7-day windows
        assertThat(param(calls.get(0), "period1"))
                .isEqualTo(NOW.minus(Duration.ofDays(29)).getEpochSecond());
        assertThat(param(calls.get(4), "period2")).isEqualTo(NOW.getEpochSecond());
        assertThat(calls.get(0).getPath()).isEqualTo("/v8/finance/chart/AAPL");
        assertThat(calls.get(0).getQuery()).contains("interval=1m").contains("includePrePost=false");
    }

    @Test
    void dayBarsComeInOneRequestWhateverTheSpan() {
        List<URI> calls = new ArrayList<>();
        YahooChart yahoo = yahoo(uri -> new YahooChart.Response(200, chart(new long[0], new Double[0])), calls);

        yahoo.bars("AAPL", "1Day", NOW.minus(Duration.ofDays(3000)), NOW);

        assertThat(calls).hasSize(1);
        assertThat(calls.get(0).getQuery()).contains("interval=1d");
    }

    @Test
    void anUnsupportedTimeframeIsRefused() {
        YahooChart yahoo = yahoo(uri -> new YahooChart.Response(200, "{}"), new ArrayList<>());

        assertThatThrownBy(() -> yahoo.bars("AAPL", "2Hour", NOW.minus(Duration.ofDays(1)), NOW))
                .hasMessageContaining("2Hour");
    }

    @Test
    void theStatusIsCheckedOnceAMinute() {
        List<URI> calls = new ArrayList<>();
        YahooChart yahoo = yahoo(uri -> new YahooChart.Response(200, chart(new long[0], new Double[0])), calls);

        assertThat(yahoo.status().available()).isTrue();
        assertThat(yahoo.status().available()).isTrue();
        assertThat(calls).hasSize(1);
    }

    @Test
    void aFailingStatusCheckCarriesTheReason() {
        YahooChart yahoo = yahoo(uri -> new YahooChart.Response(503, ""), new ArrayList<>());

        YahooChart.YahooStatus status = yahoo.status();

        assertThat(status.available()).isFalse();
        assertThat(status.message()).contains("HTTP 503");
    }
}
