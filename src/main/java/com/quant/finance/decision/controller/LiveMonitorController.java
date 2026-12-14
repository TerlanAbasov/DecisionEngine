package com.quant.finance.decision.controller;

import com.quant.finance.decision.autotrade.AutoTradeDtos.LiveEventDto;
import com.quant.finance.decision.autotrade.AutoTradeDtos.LiveFeedDto;
import com.quant.finance.decision.autotrade.AutoTradeDtos.PageDto;
import com.quant.finance.decision.autotrade.AutoTradeDtos.PauseRequest;
import com.quant.finance.decision.autotrade.AutoTradeJob;
import com.quant.finance.decision.autotrade.AutoTradePauses;
import com.quant.finance.decision.autotrade.IbkrLiveFeed;
import com.quant.finance.decision.autotrade.LiveEventEntity;
import com.quant.finance.decision.autotrade.LiveEventLog;
import com.quant.finance.decision.autotrade.LiveRepairs;
import com.quant.finance.decision.autotrade.RunSummary;
import com.quant.finance.decision.data.MarketDataSettingsService;
import com.quant.finance.decision.event.Actor;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Watching and steering live trading: the job's recent runs, the IBKR live feed's state, the alert history, pauses
 * of single strategies or symbols, and hand repairs of the feed. Repairs need ADMIN (SecurityConfig); the rest is
 * open to every signed-in user, like switching auto-trading itself.
 */
@RestController
@RequestMapping("/api/autotrade")
@Slf4j
@RequiredArgsConstructor
public class LiveMonitorController {

    private final AutoTradeJob job;
    private final IbkrLiveFeed feed;
    private final MarketDataSettingsService marketData;
    private final LiveEventLog eventLog;
    private final AutoTradePauses pauses;
    private final LiveRepairs repairs;

    /** The job's latest runs that had something to look at, oldest first (in memory: empty after a restart). */
    @GetMapping("/runs")
    public List<RunSummary> runs() {
        return job.history();
    }

    @GetMapping("/live-feed")
    public LiveFeedDto liveFeed() {
        return new LiveFeedDto(marketData.current().liveChannel().name(), feed.status());
    }

    /** What happened to live data and commands, newest first; {@code kinds} (comma-separated) narrows it. */
    @GetMapping("/live-events")
    public PageDto<LiveEventDto> liveEvents(
            @RequestParam(required = false) List<String> kinds,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size) {
        Page<LiveEventEntity> found = eventLog.page(kinds, page, size);
        return new PageDto<>(
                found.stream().map(LiveEventDto::of).toList(),
                found.getTotalElements(),
                found.getNumber(),
                found.getSize());
    }

    @GetMapping("/pauses")
    public List<AutoTradePauses.Pause> pauses() {
        return pauses.list();
    }

    /** Auto-trading skips the strategy or symbol until it is resumed; the switch stays on. */
    @PostMapping("/pauses")
    public List<AutoTradePauses.Pause> pause(@RequestBody PauseRequest request) {
        if (request == null || request.kind() == null) {
            throw new IllegalArgumentException("kind is required (STRATEGY or SYMBOL)");
        }
        log.info("POST /autotrade/pauses {} {}", request.kind(), request.name());
        pauses.pause(request.kind(), request.name(), Actor.current());
        return pauses.list();
    }

    @DeleteMapping("/pauses/{kind}/{name}")
    public List<AutoTradePauses.Pause> resume(@PathVariable AutoTradePauses.Kind kind, @PathVariable String name) {
        log.info("DELETE /autotrade/pauses/{}/{}", kind, name);
        pauses.resume(kind, name, Actor.current());
        return pauses.list();
    }

    /** The symbol's IBKR windows are filled from /bars on their next read. ADMIN only. */
    @PostMapping("/live-feed/{symbol}/top-up")
    public Map<String, String> topUp(@PathVariable String symbol) {
        log.info("POST /autotrade/live-feed/{}/top-up", symbol);
        return Map.of("message", repairs.topUp(symbol, Actor.current()));
    }

    /** ExecutionEngine restarts the symbol's IB streams. ADMIN only. */
    @PostMapping("/live-feed/{symbol}/resubscribe")
    public Map<String, String> resubscribe(@PathVariable String symbol) {
        log.info("POST /autotrade/live-feed/{}/resubscribe", symbol);
        return Map.of("message", repairs.resubscribe(symbol, Actor.current()));
    }
}
