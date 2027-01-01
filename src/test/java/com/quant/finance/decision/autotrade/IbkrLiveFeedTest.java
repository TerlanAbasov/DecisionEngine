package com.quant.finance.decision.autotrade;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.quant.finance.decision.autotrade.LiveDataSource.Base;
import com.quant.finance.decision.client.ExecutionEngineClient;
import com.quant.finance.decision.client.ExecutionEngineClient.MarketBar;
import com.quant.finance.decision.client.ExecutionEngineClient.MarketBars;
import com.quant.finance.decision.config.ApplicationProperties;
import com.quant.finance.decision.strategy.BarSeries;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;

class IbkrLiveFeedTest {

    /** Monday 2026-12-07 10:00:30 New York: the 15:00 bar is still forming. */
    private static final Instant NOW = Instant.parse("2026-12-07T15:00:30Z");

    private final MutableClock clock = new MutableClock(NOW);
    private final ExecutionEngineClient api = mock(ExecutionEngineClient.class);
    private final LiveBarStore store = mock(LiveBarStore.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final FeedConnection connection = mock(FeedConnection.class);
    /** What ExecutionEngine's /bars answers from, by time. */
    private final TreeMap<Instant, MarketBar> ib = new TreeMap<>();

    private final List<String[]> asked = new ArrayList<>();
    private IbkrLiveFeed feed;

    @BeforeEach
    void setUp() {
        for (String minute : List.of("14:55", "14:56", "14:57", "14:58", "14:59", "15:00")) {
            Instant time = at(minute);
            ib.put(time, new MarketBar(time.toString(), 1, 2, 0.5, close(minute), 100));
        }
        when(api.bars(eq("AAPL"), eq("1Min"), anyString(), anyString(), any())).thenAnswer(inv -> {
            Instant from = Instant.parse(inv.getArgument(2));
            Instant to = Instant.parse(inv.getArgument(3));
            asked.add(new String[] {inv.getArgument(2), inv.getArgument(3)});
            return new MarketBars(
                    "AAPL",
                    "1Min",
                    "ib",
                    List.copyOf(ib.subMap(from, true, to, false).values()));
        });
        when(store.load(anyString(), any(), any(), any())).thenReturn(LiveBarStore.Cached.NONE);
        feed = new IbkrLiveFeed(api, store, events, new ApplicationProperties(), clock, Runnable::run, connection);
    }

    private static Instant at(String minute) {
        return Instant.parse("2026-12-07T" + minute + ":00Z");
    }

    private static double close(String minute) {
        return Integer.parseInt(minute.substring(3));
    }

    private static BarWindow.Bar bar(double close) {
        return new BarWindow.Bar(1, 2, 0.5, close, 100);
    }

    private BarSeries read() {
        return feed.bars("AAPL", Base.MIN1, 1);
    }

    private void event(String id, String name, String minute, double close) {
        feed.onEvent(new SseParser.Event(id, name, """
                {"symbol":"AAPL","timeframe":"1Min","time":"%s","open":1,"high":2,"low":0.5,"close":%s,"volume":100}""".formatted(at(minute), close)));
    }

    @Test
    void aWindowStartsFromTheCacheAndExtendsItWithWhatClosedSince() {
        Map<Instant, BarWindow.Bar> cached = new LinkedHashMap<>();
        cached.put(at("14:55"), bar(55));
        cached.put(at("14:56"), bar(56));
        when(store.load(eq("AAPL"), eq(Base.MIN1), any(), any()))
                .thenReturn(new LiveBarStore.Cached(cached, at("14:56")));

        BarSeries series = read();

        assertThat(series.date).containsExactly(at("14:55"), at("14:56"), at("14:57"), at("14:58"), at("14:59"));
        assertThat(asked).singleElement().satisfies(call -> assertThat(call[0]).isEqualTo("2026-12-07T14:56:00Z"));
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<Instant, BarWindow.Bar>> stored = ArgumentCaptor.forClass(Map.class);
        verify(store).save(eq("AAPL"), eq(Base.MIN1), stored.capture());
        assertThat(stored.getValue())
                .containsOnlyKeys(at("14:57"), at("14:58"), at("14:59")); // the forming 15:00 is not
    }

    @Test
    void aSymbolNotCachedAtThisTimeframeIsReadButNotStored() {
        BarSeries series = read();

        assertThat(series.date).hasSize(5);
        verify(store, never()).save(anyString(), any(), any());
    }

    @Test
    void whileTheStreamDeliversReadsFetchNothingAndPushedBarsAreStoredAndAnnounced() {
        when(store.load(eq("AAPL"), eq(Base.MIN1), any(), any()))
                .thenReturn(new LiveBarStore.Cached(Map.of(at("14:59"), bar(59)), at("14:59")));
        feed.onStreamOpened();
        read();

        event("b:1", "bar", "15:00", 60.5);
        clock.advance(Duration.ofSeconds(35));
        BarSeries series = read();

        assertThat(asked).hasSize(1); // the seed only
        assertThat(series.date[series.date.length - 1]).isEqualTo(at("15:00"));
        assertThat(series.close[series.close.length - 1]).isEqualTo(60.5);
        verify(store).save("AAPL", Base.MIN1, Map.of(at("15:00"), bar(60.5)));
        verify(events).publishEvent(new LiveBarsArrived("AAPL", Base.MIN1, at("15:00")));
        assertThat(feed.dataThrough("AAPL", Base.MIN1)).isEqualTo(at("15:01"));
    }

    @Test
    void aForcedTopUpRefillsTheSymbolsWindowOnItsNextReadAndShowsInTheStatus() {
        feed.onStreamOpened();
        read();
        assertThat(feed.forceTopUp("MSFT")).isZero();

        assertThat(feed.forceTopUp("aapl")).isEqualTo(1);

        IbkrLiveFeed.WindowStatus window = feed.status().windows().get(0);
        assertThat(window.symbol()).isEqualTo("AAPL");
        assertThat(window.gap()).isTrue();
        assertThat(feed.streamedTimeframes("AAPL")).containsExactly("1Min");
        assertThat(feed.dataThrough("AAPL", Base.MIN1)).isNull();
        read();
        assertThat(asked).hasSize(2);
        assertThat(feed.status().windows().get(0).gap()).isFalse();
    }

    @Test
    void lostEventsAndResetsAreRecordedAsIncidents() {
        feed.onStreamOpened();
        read();
        event("b:1", "bar", "15:00", 60);
        event("b:5", "bar", "15:01", 61);
        feed.onEvent(new SseParser.Event("c:1", "reset", "{\"reason\":\"restart\"}"));

        ArgumentCaptor<Object> published = ArgumentCaptor.forClass(Object.class);
        verify(events, org.mockito.Mockito.atLeastOnce()).publishEvent(published.capture());
        assertThat(published.getAllValues().stream()
                        .filter(LiveIncident.class::isInstance)
                        .map(e -> ((LiveIncident) e).kind()))
                .containsExactly(LiveIncident.Kind.GAP, LiveIncident.Kind.RESET);
        assertThat(feed.status().streaming()).isTrue();
    }

    @Test
    void withoutTheStreamEveryReadTopsUpFromTheNewestBar() {
        read();
        clock.set(Instant.parse("2026-12-07T15:01:05Z"));

        BarSeries series = read();

        assertThat(asked).hasSize(2);
        assertThat(asked.get(1)[0]).isEqualTo("2026-12-07T14:59:00Z");
        assertThat(series.date[series.date.length - 1]).isEqualTo(at("15:00"));
        assertThat(feed.dataThrough("AAPL", Base.MIN1)).isNull(); // not streaming: completeness unknown
    }

    @Test
    void aRestartedStreamLeavesAGapThatTheNextReadFillsFromBeforeIt() {
        feed.onStreamOpened();
        read();
        event("b:1", "subscribed", "15:00", 0);
        event("b:2", "bar", "15:01", 61); // pushed after the gap: 15:00 is missing
        assertThat(feed.dataThrough("AAPL", Base.MIN1)).isNull();

        clock.set(Instant.parse("2026-12-07T15:02:05Z"));
        feed.onActivity(); // a heartbeat: the stream is still there
        BarSeries series = read();

        assertThat(asked.get(asked.size() - 1)[0]).isEqualTo("2026-12-07T14:59:00Z");
        assertThat(series.date).contains(at("15:00"), at("15:01"));
        assertThat(feed.dataThrough("AAPL", Base.MIN1)).isEqualTo(at("15:02"));
    }

    @Test
    void aSkippedEventOrANewBootMeansEventsWereLost() {
        feed.onStreamOpened();
        read();
        event("b:1", "bar", "15:00", 60);
        assertThat(feed.dataThrough("AAPL", Base.MIN1)).isNotNull();

        event("b:3", "bar", "15:01", 61);

        assertThat(feed.dataThrough("AAPL", Base.MIN1)).isNull();
    }

    @Test
    void aRevisedBarReplacesTheOneHeldAndItsStoredRow() {
        when(store.load(eq("AAPL"), eq(Base.MIN1), any(), any()))
                .thenReturn(new LiveBarStore.Cached(Map.of(at("14:59"), bar(59)), at("14:59")));
        feed.onStreamOpened();
        read();

        event("b:1", "revised", "14:58", 57.5);

        verify(store).save("AAPL", Base.MIN1, Map.of(at("14:58"), bar(57.5)));
        BarSeries series = read();
        assertThat(series.close[series.date.length - 2]).isEqualTo(57.5);
        verify(events, never()).publishEvent(any());
    }

    @Test
    void onAMarketHolidayAWindowWithoutNewBarsIsNotBehind() {
        MarketCalendar calendar = mock(MarketCalendar.class);
        when(calendar.regularOpen(any())).thenReturn(false); // IB's calendar: closed although a weekday
        org.springframework.test.util.ReflectionTestUtils.setField(feed, "calendar", calendar);
        feed.onStreamOpened();
        read(); // newest bar 14:59

        clock.set(Instant.parse("2026-12-07T15:10:00Z"));
        feed.onActivity();

        assertThat(feed.status().windows().get(0).behind()).isFalse();
        assertThat(feed.dataThrough("AAPL", Base.MIN1)).isEqualTo(at("15:00"));
    }

    @Test
    void aWindowThatStopsGettingBarsInRegularHoursIsReadFromBarsEvenWhileTheStreamIsUp() {
        feed.onStreamOpened();
        read(); // newest bar 14:59
        clock.set(Instant.parse("2026-12-07T15:01:30Z"));
        feed.onActivity(); // heartbeats keep coming
        assertThat(feed.dataThrough("AAPL", Base.MIN1)).isEqualTo(at("15:00")); // 90 s behind: still trusted

        clock.set(Instant.parse("2026-12-07T15:02:30Z"));
        feed.onActivity();
        assertThat(feed.dataThrough("AAPL", Base.MIN1)).isNull();
        read();

        assertThat(asked).hasSize(2);
        assertThat(asked.get(1)[0]).isEqualTo("2026-12-07T14:59:00Z");
    }

    @Test
    void outsideRegularHoursAQuietWindowIsStillTrusted() {
        clock.set(Instant.parse("2026-12-07T22:00:30Z")); // 17:00 New York
        ib.put(Instant.parse("2026-12-07T21:50:00Z"), new MarketBar("2026-12-07T21:50:00Z", 1, 2, 0.5, 50, 100));
        feed.onStreamOpened();
        read();
        clock.advance(Duration.ofMinutes(5));
        feed.onActivity();

        read();

        assertThat(asked).hasSize(1);
        assertThat(feed.dataThrough("AAPL", Base.MIN1)).isEqualTo(Instant.parse("2026-12-07T21:51:00Z"));
    }

    @Test
    void aFailedWriteIsRetriedWithTheNextOneSoPriceBarKeepsNoHole() {
        when(store.load(eq("AAPL"), eq(Base.MIN1), any(), any()))
                .thenReturn(new LiveBarStore.Cached(Map.of(at("14:59"), bar(59)), at("14:59")));
        doThrow(new IllegalStateException("database down"))
                .doNothing()
                .when(store)
                .save(eq("AAPL"), eq(Base.MIN1), any());
        feed.onStreamOpened();
        read();

        event("b:1", "bar", "15:00", 60);
        event("b:2", "bar", "15:01", 61);
        event("b:3", "bar", "15:02", 62);

        verify(store).save("AAPL", Base.MIN1, Map.of(at("15:00"), bar(60)));
        verify(store).save("AAPL", Base.MIN1, Map.of(at("15:00"), bar(60), at("15:01"), bar(61)));
        verify(store).save("AAPL", Base.MIN1, Map.of(at("15:02"), bar(62))); // 15:01 went through: only what's new
    }

    @Test
    void theStreamsAskedForFollowWhatIsReadAndAreResentEveryMinute() {
        read();
        feed.maintain();
        feed.maintain();
        verify(api, times(1))
                .replaceSubscriptions("1Min", new ExecutionEngineClient.SubscriptionRequest(List.of("AAPL")));

        clock.advance(Duration.ofSeconds(61));
        feed.maintain();
        verify(api, times(2))
                .replaceSubscriptions("1Min", new ExecutionEngineClient.SubscriptionRequest(List.of("AAPL")));

        clock.advance(Duration.ofMinutes(31));
        feed.maintain();
        verify(api).replaceSubscriptions("1Min", new ExecutionEngineClient.SubscriptionRequest(List.of()));
        assertThat(feed.keys()).isEmpty();
    }

    @Test
    void aQuietStreamIsNoLongerTrustedAndIsReconnected() {
        feed.onStreamOpened();
        read();
        assertThat(feed.isStreaming()).isTrue();

        clock.advance(IbkrLiveFeed.QUIET_LIMIT);
        feed.maintain();

        assertThat(feed.isStreaming()).isFalse();
        verify(connection).close();
    }

    @Test
    void barsEndAMinuteLaterOrAtTheNextNewYorkMidnight() {
        assertThat(IbkrLiveFeed.end(Base.MIN1, at("14:59"))).isEqualTo(at("15:00"));
        assertThat(IbkrLiveFeed.end(Base.DAY1, Instant.parse("2026-12-07T05:00:00Z")))
                .isEqualTo(Instant.parse("2026-12-08T05:00:00Z"));
        assertThat(IbkrLiveFeed.end(Base.DAY1, Instant.parse("2026-03-07T05:00:00Z"))) // DST starts on the 8th
                .isEqualTo(Instant.parse("2026-03-08T05:00:00Z"));
    }

    /** A clock the test moves. */
    private static final class MutableClock extends Clock {
        private Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        void set(Instant instant) {
            now = instant;
        }

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
