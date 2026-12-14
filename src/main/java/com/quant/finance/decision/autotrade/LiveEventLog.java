package com.quant.finance.decision.autotrade;

import jakarta.annotation.PreDestroy;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;

/**
 * Keeps every {@link LiveIncident} in live_event, written from a background thread so the feed's reader and the
 * trading tick never wait for the database. Rows older than {@link #KEEP} are purged once a day.
 */
@Slf4j
@Service
public class LiveEventLog {

    static final Duration KEEP = Duration.ofDays(30);

    private final LiveEventRepository repo;
    private final Clock clock;
    private final ExecutorService writer = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "live-event-log");
        thread.setDaemon(true);
        return thread;
    });

    public LiveEventLog(LiveEventRepository repo, Clock clock) {
        this.repo = repo;
        this.clock = clock;
    }

    @EventListener
    public void on(LiveIncident incident) {
        writer.execute(() -> save(incident));
    }

    void save(LiveIncident incident) {
        try {
            LiveEventEntity row = new LiveEventEntity();
            row.setAt(incident.at() == null ? clock.instant() : incident.at());
            row.setKind(incident.kind().name());
            row.setSymbol(incident.symbol());
            String detail = incident.detail();
            row.setDetail(
                    detail == null || detail.length() <= LiveEventEntity.DETAIL_LENGTH
                            ? detail
                            : detail.substring(0, LiveEventEntity.DETAIL_LENGTH - 1) + "…");
            repo.save(row);
        } catch (RuntimeException e) {
            log.warn("Live events: could not record {}: {}", incident.kind(), e.toString());
        }
    }

    /** Newest first; {@code kinds} empty: every kind. */
    public Page<LiveEventEntity> page(List<String> kinds, int page, int size) {
        PageRequest request = PageRequest.of(
                Math.max(0, page), Math.min(Math.max(1, size), 200), Sort.by(Sort.Direction.DESC, "at", "id"));
        return kinds == null || kinds.isEmpty() ? repo.findAll(request) : repo.findByKindIn(kinds, request);
    }

    public List<LiveEventEntity> since(Instant since) {
        return repo.findByAtGreaterThanEqual(since);
    }

    /** Drops rows older than {@link #KEEP}; {@link LiveMonitor} calls it now and then. */
    void purge() {
        try {
            int deleted = repo.deleteOlderThan(clock.instant().minus(KEEP));
            if (deleted > 0) {
                log.info("Live events: purged {} older than {} days", deleted, KEEP.toDays());
            }
        } catch (RuntimeException e) {
            log.warn("Live events: purge failed: {}", e.toString());
        }
    }

    @PreDestroy
    void shutdown() {
        writer.shutdown();
    }
}
