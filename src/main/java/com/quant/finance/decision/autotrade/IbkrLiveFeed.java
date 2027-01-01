package com.quant.finance.decision.autotrade;

import com.quant.finance.decision.auth.JwtService;
import com.quant.finance.decision.autotrade.LiveDataSource.Base;
import com.quant.finance.decision.client.ExecutionEngineClient;
import com.quant.finance.decision.client.ExecutionEngineClient.MarketBar;
import com.quant.finance.decision.config.ApplicationProperties;
import com.quant.finance.decision.strategy.BarSeries;
import feign.FeignException;
import jakarta.annotation.PreDestroy;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Lazy;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * The IBKR bar windows auto-trading reads, owned here: each is seeded from price_bar plus ExecutionEngine's
 * {@code /bars}, then kept current by the closed bars ExecutionEngine pushes over its event stream. Closed bars are
 * stored in price_bar when the symbol's cache is kept at that timeframe (see {@link LiveBarStore}).
 *
 * <p>Which symbols ExecutionEngine streams follows what is read: a window read in the last
 * {@code live-idle-minutes} is subscribed, the list is sent on every change, on every (re)connect and every minute.
 * When the stream is down (or ExecutionEngine has none), each read tops the window up from {@code /bars} instead, so
 * trading goes on; a gap the stream reports (a restarted stream, a reset, a missed event) is filled the same way on
 * the next read.
 */
@Slf4j
@Component
public class IbkrLiveFeed {

    static final ZoneId NEW_YORK = ZoneId.of("America/New_York");
    /** ExecutionEngine sends a heartbeat every 15 s; this long without anything means the stream is dead. */
    static final Duration QUIET_LIMIT = Duration.ofSeconds(45);
    /**
     * In regular hours, a 1-minute window whose newest bar ended longer ago than this is not trusted even while the
     * stream is up (an IB stream can freeze without an error): it is topped up from /bars before it is read.
     */
    static final Duration FRESH_WITHIN = Duration.ofMinutes(2);

    private static final LocalTime REGULAR_OPEN = LocalTime.of(9, 30);
    private static final LocalTime REGULAR_CLOSE = LocalTime.of(16, 0);

    private static final Duration RESEND_EVERY = Duration.ofSeconds(60);
    private static final Duration RECONNECT_MAX = Duration.ofSeconds(30);
    private static final Duration WARN_EVERY = Duration.ofMinutes(5);
    private static final ObjectMapper JSON = new ObjectMapper();

    /** One window: a symbol at a base. */
    record Key(String symbol, Base base) {}

    private final ExecutionEngineClient executionEngine;
    private final LiveBarStore store;
    private final ApplicationEventPublisher events;
    private final ApplicationProperties properties;
    private final Clock clock;
    private final Executor storeWriter;
    private final FeedConnection connection;
    private final Map<Key, Window> windows = new ConcurrentHashMap<>();
    private final Map<String, Instant> lastWarned = new ConcurrentHashMap<>();

    private volatile boolean connected;
    private volatile Instant connectedSince;
    private volatile Instant downSince;
    private volatile Instant lastActivity;
    private volatile String lastEventId;
    private volatile boolean resendNeeded = true;
    private Map<Base, Set<String>> lastSent = new EnumMap<>(Base.class);
    private Instant lastSentAt;

    private volatile boolean running;
    private Thread reader;
    private ScheduledExecutorService maintenance;
    private ExecutorService ownStoreWriter;
    /** IB's market calendar through ExecutionEngine: holidays and early closes for {@link #isBehind}. */
    @Lazy
    @Autowired(required = false)
    private MarketCalendar calendar;

    @Autowired
    public IbkrLiveFeed(
            ExecutionEngineClient executionEngine,
            LiveBarStore store,
            ApplicationEventPublisher events,
            ApplicationProperties properties,
            JwtService jwtService) {
        this(
                executionEngine,
                store,
                events,
                properties,
                Clock.systemUTC(),
                Executors.newSingleThreadExecutor(daemon("ibkr-live-store")),
                new FeedConnection(
                        () -> properties.getExecutionEngine().getUrl(), () -> jwtService.issueServiceToken(null)));
        this.ownStoreWriter = (ExecutorService) storeWriter;
    }

    IbkrLiveFeed(
            ExecutionEngineClient executionEngine,
            LiveBarStore store,
            ApplicationEventPublisher events,
            ApplicationProperties properties,
            Clock clock,
            Executor storeWriter,
            FeedConnection connection) {
        this.executionEngine = executionEngine;
        this.store = store;
        this.events = events;
        this.properties = properties;
        this.clock = clock;
        this.storeWriter = storeWriter;
        this.connection = connection;
    }

    @EventListener(ApplicationReadyEvent.class)
    void start() {
        String url = properties.getExecutionEngine().getUrl();
        if (url == null || url.isBlank()) {
            return;
        }
        running = true;
        maintenance = Executors.newSingleThreadScheduledExecutor(daemon("ibkr-live-maintenance"));
        maintenance.scheduleWithFixedDelay(this::safeMaintain, 5, 5, TimeUnit.SECONDS);
        if (properties.getExecutionEngine().isLiveStream()) {
            reader = new Thread(this::readLoop, "ibkr-live-stream");
            reader.setDaemon(true);
            reader.start();
        }
    }

    @PreDestroy
    void stop() {
        running = false;
        connection.close();
        if (maintenance != null) {
            maintenance.shutdownNow();
        }
        if (ownStoreWriter != null) {
            ownStoreWriter.shutdown();
        }
    }

    // ---------------------------------------------------------------- reads

    /** The symbol's closed bars at {@code base} over at least {@code lookbackDays}, oldest first. */
    public BarSeries bars(String symbol, Base base, int lookbackDays) {
        Key key = new Key(symbol, base);
        Window window = windows.computeIfAbsent(key, k -> new Window());
        Duration lookback = Duration.ofDays(Math.max(1, lookbackDays));
        synchronized (window.loading) { // one loader per window; the stream only waits for the short merges
            Instant now = clock.instant();
            Instant keepFrom;
            Instant coveredFrom;
            boolean topUp;
            synchronized (window) {
                if (lookback.compareTo(window.lookback) > 0) {
                    window.lookback = lookback;
                }
                keepFrom = now.minus(window.lookback);
                coveredFrom = window.bars.coveredFrom();
                boolean behind = isBehind(key, window, now);
                topUp = window.needsTopUp || !isStreaming() || behind;
                if (behind && isStreaming() && !window.needsTopUp) {
                    warnThrottled(
                            "behind",
                            "IBKR live bars: {} has no bar since {} although the stream is up; reading /bars",
                            symbol,
                            window.bars.lastBarTime());
                }
            }
            if (coveredFrom == null) {
                seed(key, window, keepFrom, now);
            } else {
                if (keepFrom.isBefore(coveredFrom)) {
                    backfillOlder(key, window, keepFrom, coveredFrom);
                }
                if (topUp) {
                    topUp(key, window, now);
                }
            }
            synchronized (window) {
                window.lastRead = now;
                return window.bars.series(symbol, now.minus(lookback), keepFrom);
            }
        }
    }

    /**
     * End of the newest bar that is known complete for a symbol (while the stream delivers and the window has no
     * gap), or null when that can't be said: the check then waits for the usual grace instead.
     */
    public Instant dataThrough(String symbol, Base base) {
        Window window = windows.get(new Key(symbol, base));
        if (window == null || !isStreaming()) {
            return null;
        }
        synchronized (window) {
            Instant last = window.bars.lastBarTime();
            boolean trusted = !window.needsTopUp
                    && last != null
                    && window.bars.coveredFrom() != null
                    && !isBehind(new Key(symbol, base), window, clock.instant());
            return trusted ? end(base, last) : null;
        }
    }

    /** Whether the event stream is connected and delivering (events or heartbeats). */
    public boolean isStreaming() {
        Instant activity = lastActivity;
        return connected && activity != null && clock.instant().isBefore(activity.plus(QUIET_LIMIT));
    }

    /** First use: price_bar's cached bars, then ExecutionEngine for whatever is newer. */
    private void seed(Key key, Window window, Instant from, Instant now) {
        LiveBarStore.Cached cached = store.load(key.symbol(), key.base(), from, now);
        Instant fetchFrom = cached.bars().isEmpty() ? from : last(cached.bars());
        Map<Instant, BarWindow.Bar> fetched = fetchClosed(key, fetchFrom, now);
        // the cache can be extended only from its newest bar on; a cache that ends before the window has a gap
        boolean contiguous = cached.newest() != null && !cached.newest().isBefore(fetchFrom);
        Map<Instant, BarWindow.Bar> toStore;
        synchronized (window) {
            window.bars.fill(cached.bars());
            window.bars.fill(fetched);
            window.bars.coveredFrom(from);
            window.persistedThrough = contiguous ? cached.newest() : null;
            toStore = unstored(window);
        }
        store(key, window, toStore);
        log.info(
                "IBKR live bars: {} {} seeded with {} cached and {} fetched bar(s){}",
                key.symbol(),
                key.base(),
                cached.bars().size(),
                fetched.size(),
                contiguous ? "" : " (price_bar not extended: not cached at this timeframe, or too old)");
    }

    /** A longer lookback than before: the older part, from price_bar and ExecutionEngine. Not stored (it's older). */
    private void backfillOlder(Key key, Window window, Instant from, Instant to) {
        LiveBarStore.Cached cached = store.load(key.symbol(), key.base(), from, to);
        Instant fetchFrom = cached.bars().isEmpty() ? from : last(cached.bars());
        Map<Instant, BarWindow.Bar> fetched = fetchFrom.isBefore(to) ? fetchClosed(key, fetchFrom, to) : Map.of();
        synchronized (window) {
            window.bars.fill(cached.bars());
            window.bars.fill(fetched);
            window.bars.coveredFrom(from);
        }
    }

    /** From the newest bar before the gap (or the newest bar held) to now, from ExecutionEngine. */
    private void topUp(Key key, Window window, Instant now) {
        Instant from;
        synchronized (window) {
            from = window.needsTopUp && window.topUpFrom != null ? window.topUpFrom : window.bars.lastBarTime();
            if (from == null) {
                from = window.bars.coveredFrom();
            }
        }
        Map<Instant, BarWindow.Bar> fetched = fetchClosed(key, from, now);
        Map<Instant, BarWindow.Bar> toStore;
        synchronized (window) {
            window.bars.fill(fetched);
            window.needsTopUp = false;
            window.topUpFrom = null;
            toStore = unstored(window);
        }
        store(key, window, toStore);
    }

    /** ExecutionEngine's bars with {@code from <= time < to} that are complete by {@code to}. */
    private Map<Instant, BarWindow.Bar> fetchClosed(Key key, Instant from, Instant to) {
        Duration step = key.base() == Base.MIN1
                ? Duration.ofDays(Math.max(1, properties.getExecutionEngine().getIntradayDaysPerCall()))
                : Duration.between(from, to).plusDays(1);
        Map<Instant, BarWindow.Bar> out = new TreeMap<>();
        for (Instant start = from; start.isBefore(to); start = start.plus(step)) {
            Instant end = start.plus(step).isBefore(to) ? start.plus(step) : to;
            List<MarketBar> bars;
            try {
                bars = executionEngine
                        .bars(
                                key.symbol(),
                                key.base().alpacaTimeframe,
                                start.toString(),
                                end.toString(),
                                ExecutionEngineClient.MARKET_DATA_TIMEOUTS)
                        .bars();
            } catch (FeignException e) {
                throw new IllegalStateException(
                        "IBKR live bars for " + key.symbol() + " failed: " + ExecutionEngineClient.describe(e), e);
            }
            for (MarketBar bar : bars == null ? List.<MarketBar>of() : bars) {
                Instant time = Instant.parse(bar.time());
                if (!end(key.base(), time).isAfter(to)) {
                    out.put(time, new BarWindow.Bar(bar.open(), bar.high(), bar.low(), bar.close(), bar.volume()));
                }
            }
        }
        return out;
    }

    // ---------------------------------------------------------------- the event stream

    /** One event from ExecutionEngine's stream. */
    void onEvent(SseParser.Event event) {
        lastActivity = clock.instant();
        if (event.id() != null && !"reset".equals(event.name())) {
            checkContinuity(event.id());
        }
        if (event.id() != null) {
            lastEventId = event.id();
        }
        switch (event.name()) {
            case "bar" -> onBar(event.data(), false);
            case "revised" -> onBar(event.data(), true);
            case "subscribed" -> onSubscribed(event.data());
            case "stale" -> {
                log.warn("IBKR live bars: ExecutionEngine is restarting a quiet stream: {}", event.data());
                incident(
                        LiveIncident.Kind.STALE, symbolOf(event.data()), "ExecutionEngine restarted a quiet IB stream");
            }
            case "reset" -> {
                log.info("IBKR live bars: ExecutionEngine could not replay what was missed; backfilling all windows");
                windows.values().forEach(IbkrLiveFeed::markGap);
                incident(
                        LiveIncident.Kind.RESET,
                        null,
                        "ExecutionEngine could not replay missed events; every window is filled from /bars");
            }
            default -> log.debug("IBKR live bars: ignoring event {}", event.name());
        }
    }

    /** The stream answered: from now on it is trusted (while it keeps talking), and the subscriptions go out again. */
    void onStreamOpened() {
        connected = true;
        connectedSince = clock.instant();
        downSince = null;
        lastActivity = clock.instant();
        resendNeeded = true;
        log.info("IBKR live bars: connected to ExecutionEngine's stream (last event {})", lastEventId);
    }

    /** The stream ended or failed. */
    void onStreamClosed() {
        if (connected || downSince == null) {
            downSince = clock.instant();
        }
        connected = false;
    }

    /** A heartbeat (or any comment) from the stream. */
    void onActivity() {
        lastActivity = clock.instant();
    }

    /** Ids are {@code <boot>:<seq>}: a new boot or a skipped seq means events were lost. */
    private void checkContinuity(String id) {
        String previous = lastEventId;
        if (previous == null) {
            return;
        }
        int colon = id.indexOf(':');
        int previousColon = previous.indexOf(':');
        boolean continuous;
        try {
            continuous = colon > 0
                    && previousColon > 0
                    && id.substring(0, colon).equals(previous.substring(0, previousColon))
                    && Long.parseLong(id.substring(colon + 1))
                            == Long.parseLong(previous.substring(previousColon + 1)) + 1;
        } catch (NumberFormatException e) {
            continuous = false;
        }
        if (!continuous) {
            log.warn("IBKR live bars: events lost between {} and {}; backfilling all windows", previous, id);
            windows.values().forEach(IbkrLiveFeed::markGap);
            incident(
                    LiveIncident.Kind.GAP,
                    null,
                    "Events lost between " + previous + " and " + id + "; every window is filled from /bars");
        }
    }

    private void onBar(String data, boolean revised) {
        JsonNode node = JSON.readTree(data);
        Base base = base(node.path("timeframe").asString());
        if (base == null) {
            return;
        }
        Key key = new Key(node.path("symbol").asString(), base);
        Window window = windows.get(key);
        if (window == null) {
            return; // nobody reads this symbol (any more)
        }
        Instant time = Instant.parse(node.path("time").asString());
        BarWindow.Bar bar = new BarWindow.Bar(
                node.path("open").asDouble(),
                node.path("high").asDouble(),
                node.path("low").asDouble(),
                node.path("close").asDouble(),
                node.path("volume").asDouble());
        Map<Instant, BarWindow.Bar> toStore = Map.of();
        synchronized (window) {
            window.bars.put(time, bar);
            if (window.persistedThrough != null && !window.needsTopUp) {
                if (revised && !time.isAfter(window.persistedThrough)) {
                    toStore = Map.of(time, bar);
                } else {
                    toStore = unstored(window);
                }
            }
        }
        store(key, window, toStore);
        if (!revised) {
            events.publishEvent(new LiveBarsArrived(key.symbol(), base, time));
        }
    }

    private void onSubscribed(String data) {
        JsonNode node = JSON.readTree(data);
        Base base = base(node.path("timeframe").asString());
        Window window =
                base == null ? null : windows.get(new Key(node.path("symbol").asString(), base));
        if (window != null) {
            markGap(window); // what closed while the stream was down comes from /bars on the next read
        }
    }

    private void readLoop() {
        Duration wait = Duration.ofSeconds(1);
        while (running) {
            if (windows.isEmpty()) {
                sleep(Duration.ofSeconds(1));
                continue;
            }
            Instant opened = clock.instant();
            try {
                connection.run(lastEventId, new SseParser(this::safeOnEvent, this::onActivity), this::onStreamOpened);
                warnThrottled("ended", "IBKR live bars: ExecutionEngine's stream ended; reconnecting");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            } catch (Exception e) {
                warnThrottled(
                        "failed", "IBKR live bars: stream unavailable ({}); reading /bars meanwhile", e.getMessage());
            } finally {
                onStreamClosed();
            }
            wait = Duration.between(opened, clock.instant()).compareTo(Duration.ofMinutes(1)) > 0
                    ? Duration.ofSeconds(1)
                    : min(wait.multipliedBy(2), RECONNECT_MAX);
            sleep(wait);
        }
    }

    private void safeOnEvent(SseParser.Event event) {
        try {
            onEvent(event);
        } catch (RuntimeException e) {
            log.warn("IBKR live bars: could not handle {} event {}: {}", event.name(), event.id(), e.toString());
        }
    }

    // ---------------------------------------------------------------- subscriptions and upkeep

    /**
     * Drops windows nobody read for live-idle-minutes, sends ExecutionEngine the symbols to stream when they changed
     * (or every minute, which keeps the subscriptions alive), and ends a connection that went quiet.
     */
    void maintain() {
        Instant now = clock.instant();
        Duration idle =
                Duration.ofMinutes(Math.max(1, properties.getExecutionEngine().getLiveIdleMinutes()));
        for (Iterator<Map.Entry<Key, Window>> it = windows.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<Key, Window> entry = it.next();
            Instant lastRead = entry.getValue().lastRead;
            if (lastRead != null && lastRead.plus(idle).isBefore(now)) {
                it.remove();
                log.info(
                        "IBKR live bars: {} {} not read for {} min; dropped",
                        entry.getKey().symbol(),
                        entry.getKey().base(),
                        idle.toMinutes());
            }
        }
        Map<Base, Set<String>> wanted = wanted();
        boolean due = resendNeeded
                || !wanted.equals(lastSent)
                || lastSentAt == null
                || !now.isBefore(lastSentAt.plus(RESEND_EVERY));
        boolean anything = !wanted.isEmpty() || !lastSent.isEmpty();
        if (due && anything && sendSubscriptions(wanted)) {
            lastSent = wanted;
            lastSentAt = now;
            resendNeeded = false;
        }
        Instant activity = lastActivity;
        if (connected && activity != null && !now.isBefore(activity.plus(QUIET_LIMIT))) {
            log.warn(
                    "IBKR live bars: nothing from ExecutionEngine's stream for {} s; reconnecting",
                    QUIET_LIMIT.toSeconds());
            connection.close();
        }
    }

    /** The symbols read lately, by base (only windows that were read: a seed in progress counts once done). */
    Map<Base, Set<String>> wanted() {
        Map<Base, Set<String>> wanted = new EnumMap<>(Base.class);
        windows.forEach((key, window) -> {
            if (window.lastRead != null) {
                wanted.computeIfAbsent(key.base(), b -> new TreeSet<>()).add(key.symbol());
            }
        });
        return wanted;
    }

    private boolean sendSubscriptions(Map<Base, Set<String>> wanted) {
        try {
            for (Base base : Base.values()) {
                Set<String> symbols = wanted.getOrDefault(base, Set.of());
                if (!symbols.isEmpty() || lastSent.containsKey(base)) {
                    executionEngine.replaceSubscriptions(
                            base.alpacaTimeframe, new ExecutionEngineClient.SubscriptionRequest(List.copyOf(symbols)));
                }
            }
            if (!wanted.equals(lastSent)) {
                log.info("IBKR live bars: asked ExecutionEngine to stream {}", wanted);
            }
            return true;
        } catch (FeignException e) {
            warnThrottled(
                    "subscribe", "IBKR live bars: could not set the streams: {}", ExecutionEngineClient.describe(e));
            return false;
        }
    }

    private void safeMaintain() {
        try {
            maintain();
        } catch (RuntimeException e) {
            log.error("IBKR live bars: upkeep failed", e);
        }
    }

    // ---------------------------------------------------------------- helpers

    /**
     * Bars a window holds after the newest one price_bar is known to have. Not marked stored here: only a write that
     * succeeded moves the mark ({@link #store}), so a failed write is simply part of the next one and leaves no hole.
     * Call under the window's lock.
     */
    private static Map<Instant, BarWindow.Bar> unstored(Window window) {
        return window.persistedThrough == null ? Map.of() : window.bars.newerThan(window.persistedThrough);
    }

    /** During regular hours, a 1-minute window whose newest bar is older than {@link #FRESH_WITHIN}. Under the lock. */
    private boolean isBehind(Key key, Window window, Instant now) {
        if (key.base() != Base.MIN1 || !regularHours(now) || window.bars.coveredFrom() == null) {
            return false;
        }
        Instant last = window.bars.lastBarTime();
        return last == null || end(Base.MIN1, last).plus(FRESH_WITHIN).isBefore(now);
    }

    /** The regular session from IB's calendar (holidays and early closes), else {@link #isRegularHours}. */
    boolean regularHours(Instant now) {
        return calendar != null ? calendar.regularOpen(now) : isRegularHours(now);
    }

    /** Weekdays from 09:30 to 16:00 in New York, holidays unknown: the answer without IB's calendar. */
    static boolean isRegularHours(Instant now) {
        ZonedDateTime newYork = now.atZone(NEW_YORK);
        DayOfWeek day = newYork.getDayOfWeek();
        LocalTime time = newYork.toLocalTime();
        return day != DayOfWeek.SATURDAY
                && day != DayOfWeek.SUNDAY
                && !time.isBefore(REGULAR_OPEN)
                && time.isBefore(REGULAR_CLOSE);
    }

    /** Writes the bars off the caller's thread; once written, price_bar is known to hold everything up to the newest. */
    private void store(Key key, Window window, Map<Instant, BarWindow.Bar> bars) {
        if (bars.isEmpty()) {
            return;
        }
        Instant newest = bars.keySet().stream().max(Instant::compareTo).orElseThrow();
        storeWriter.execute(() -> {
            try {
                store.save(key.symbol(), key.base(), bars);
                synchronized (window) {
                    if (window.persistedThrough != null && newest.isAfter(window.persistedThrough)) {
                        window.persistedThrough = newest;
                    }
                }
            } catch (RuntimeException e) {
                log.warn(
                        "IBKR live bars: could not store {} bar(s) of {}: {}", bars.size(), key.symbol(), e.toString());
                incident(
                        LiveIncident.Kind.STORE_FAILED,
                        key.symbol(),
                        "Could not store " + bars.size() + " bar(s) in price_bar (retried with the next bar): " + e);
            }
        });
    }

    /** A gap opened after the newest bar held: the next read fills it from /bars and stops trusting dataThrough. */
    private static void markGap(Window window) {
        synchronized (window) {
            if (!window.needsTopUp && window.bars.coveredFrom() != null) {
                window.needsTopUp = true;
                window.topUpFrom = window.bars.lastBarTime();
            }
        }
    }

    /** When the bar that started at {@code start} ends: a minute later, or at the next New York midnight. */
    static Instant end(Base base, Instant start) {
        return base == Base.MIN1
                ? start.plusSeconds(60)
                : start.atZone(NEW_YORK).plusDays(1).toInstant();
    }

    private static Base base(String timeframe) {
        for (Base base : Base.values()) {
            if (base.alpacaTimeframe.equalsIgnoreCase(timeframe)) {
                return base;
            }
        }
        return null;
    }

    private static Instant last(Map<Instant, BarWindow.Bar> bars) {
        return bars.keySet().stream().max(Instant::compareTo).orElseThrow();
    }

    private void warnThrottled(String what, String message, Object... args) {
        Instant now = clock.instant();
        Instant last = lastWarned.get(what);
        if (last == null || !now.isBefore(last.plus(WARN_EVERY))) {
            lastWarned.put(what, now);
            log.warn(message, args);
        } else {
            log.debug(message, args);
        }
    }

    private static Duration min(Duration first, Duration second) {
        return first.compareTo(second) <= 0 ? first : second;
    }

    private static void sleep(Duration duration) {
        try {
            Thread.sleep(duration.toMillis());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static java.util.concurrent.ThreadFactory daemon(String name) {
        return runnable -> {
            Thread thread = new Thread(runnable, name);
            thread.setDaemon(true);
            return thread;
        };
    }

    /** One symbol's bars at one base; guarded by itself, {@link #loading} serialises fetches. */
    static final class Window {
        final Object loading = new Object();
        final BarWindow bars = new BarWindow();
        Duration lookback = Duration.ZERO;
        volatile Instant lastRead;
        /** A gap after {@link #topUpFrom}: fill it on the next read; until then nothing is stored. */
        boolean needsTopUp;

        Instant topUpFrom;
        /** Newest bar price_bar is known to hold (written successfully); null when this window's bars are not stored. */
        Instant persistedThrough;
    }

    // ---------------------------------------------------------------- monitoring and repair

    /** One window as monitoring shows it. */
    public record WindowStatus(
            String symbol,
            String base,
            int bars,
            Instant coveredFrom,
            Instant newestBar,
            boolean gap,
            boolean behind,
            Instant storedThrough,
            Instant lastRead) {}

    /**
     * The feed as monitoring shows it: whether ExecutionEngine's stream is configured and delivering, when it last
     * spoke, and every window. {@code connectedSince} / {@code downSince}: when the stream last came up / went down.
     */
    public record FeedStatus(
            boolean configured,
            boolean streaming,
            Instant lastActivity,
            String lastEventId,
            Instant connectedSince,
            Instant downSince,
            List<WindowStatus> windows) {}

    public FeedStatus status() {
        Instant now = clock.instant();
        List<WindowStatus> out = new ArrayList<>();
        windows.forEach((key, window) -> {
            synchronized (window) {
                out.add(new WindowStatus(
                        key.symbol(),
                        key.base().name(),
                        window.bars.size(),
                        window.bars.coveredFrom(),
                        window.bars.lastBarTime(),
                        window.needsTopUp,
                        isBehind(key, window, now),
                        window.persistedThrough,
                        window.lastRead));
            }
        });
        out.sort(java.util.Comparator.comparing(WindowStatus::symbol).thenComparing(WindowStatus::base));
        String url = properties.getExecutionEngine().getUrl();
        boolean configured =
                url != null && !url.isBlank() && properties.getExecutionEngine().isLiveStream();
        return new FeedStatus(
                configured, isStreaming(), lastActivity, lastEventId, connectedSince, downSince, List.copyOf(out));
    }

    /**
     * Stops trusting the symbol's windows: their next read fills them from /bars, as after a gap. Returns how many
     * windows were marked (0: nobody reads the symbol).
     */
    public int forceTopUp(String symbol) {
        int marked = 0;
        for (Map.Entry<Key, Window> entry : windows.entrySet()) {
            if (entry.getKey().symbol().equalsIgnoreCase(symbol)) {
                Window window = entry.getValue();
                synchronized (window) {
                    if (window.bars.coveredFrom() != null) {
                        window.needsTopUp = true;
                        if (window.topUpFrom == null) {
                            window.topUpFrom = window.bars.lastBarTime();
                        }
                        marked++;
                    }
                }
            }
        }
        return marked;
    }

    /** The timeframes (as ExecutionEngine names them) a symbol is streamed at. */
    public List<String> streamedTimeframes(String symbol) {
        return windows.keySet().stream()
                .filter(key -> key.symbol().equalsIgnoreCase(symbol))
                .map(key -> key.base().alpacaTimeframe)
                .distinct()
                .toList();
    }

    private void incident(LiveIncident.Kind kind, String symbol, String detail) {
        try {
            events.publishEvent(new LiveIncident(kind, symbol, detail, clock.instant()));
        } catch (RuntimeException e) {
            log.debug("IBKR live bars: could not publish {}: {}", kind, e.toString());
        }
    }

    private static String symbolOf(String data) {
        try {
            String symbol = JSON.readTree(data).path("symbol").asString();
            return symbol == null || symbol.isBlank() ? null : symbol;
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** Lists for tests. */
    List<Key> keys() {
        return new ArrayList<>(windows.keySet());
    }
}
