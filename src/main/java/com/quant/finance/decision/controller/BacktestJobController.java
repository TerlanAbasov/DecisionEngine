package com.quant.finance.decision.controller;

import com.quant.finance.decision.autotrade.StrategyPlan;
import com.quant.finance.decision.autotrade.StrategyPlanService;
import com.quant.finance.decision.domain.JobKind;
import com.quant.finance.decision.dto.Dtos.BacktestRequest;
import com.quant.finance.decision.dto.Dtos.EnsembleRequest;
import com.quant.finance.decision.dto.Dtos.JobDto;
import com.quant.finance.decision.dto.Dtos.LeveragedRequest;
import com.quant.finance.decision.dto.Dtos.PairsRequest;
import com.quant.finance.decision.job.BacktestJobService;
import com.quant.finance.decision.service.BacktestService;
import com.quant.finance.decision.service.EnsembleService;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Backtests as background jobs: POSTs return 202 with the job, the UI polls {@code GET /{id}} and gets the result once COMPLETED.
 * Only one job runs at a time — a second start gets 409 with the active job.
 */
@RestController
@RequestMapping("/api/backtests/jobs")
@Slf4j
public class BacktestJobController {

    private final BacktestJobService jobs;
    private final BacktestService backtests;
    private final EnsembleService ensemble;
    private final StrategyPlanService plan;

    public BacktestJobController(
            BacktestJobService jobs, BacktestService backtests, EnsembleService ensemble, StrategyPlanService plan) {
        this.jobs = jobs;
        this.backtests = backtests;
        this.ensemble = ensemble;
        this.plan = plan;
    }

    @PostMapping("/run")
    public ResponseEntity<JobDto> run(@RequestBody BacktestRequest request) {
        if (request.strategyName() == null || request.strategyName().isBlank()) {
            throw new IllegalArgumentException("strategyName is required");
        }
        return started(jobs.submit(
                JobKind.RUN,
                request.strategyName() + " · " + scope(request.symbols()) + tf(request.timeframe()),
                request,
                p -> backtests.run(request, p)));
    }

    @PostMapping("/run-all")
    public ResponseEntity<JobDto> runAll(@RequestBody BacktestRequest request) {
        int picked =
                request.strategyNames() == null ? 0 : request.strategyNames().size();
        String what = picked > 0 ? picked + " picked strateg" + (picked == 1 ? "y" : "ies") : "All strategies";
        return started(jobs.submit(
                JobKind.RUN_ALL,
                what + " · " + scope(request.symbols()) + tf(request.timeframe()),
                request,
                p -> backtests.runAll(request, p)));
    }

    /**
     * Backtests the saved strategy plan: every active row's strategy on its own tickers, in parallel, each on its recommended timeframe
     * unless the request names one. The request's symbols and strategy fields are ignored; dates, capital, costs and risk apply to all.
     */
    @PostMapping("/plan")
    public ResponseEntity<JobDto> plan(@RequestBody BacktestRequest request) {
        StrategyPlan current = plan.current();
        if (!current.inUse()) {
            throw new IllegalArgumentException(
                    "The strategy plan has no active rows — add strategies and tickers on the Auto Trading tab first.");
        }
        Map<String, List<String>> symbolsByStrategy = current.symbolsByStrategy();
        return started(jobs.submit(
                JobKind.PLAN,
                "Strategy plan · " + current.active().size() + " strateg"
                        + (current.active().size() == 1 ? "y" : "ies") + ", " + current.pairs() + " pair"
                        + (current.pairs() == 1 ? "" : "s") + tf(request.timeframe()),
                request,
                p -> backtests.runPlan(request, symbolsByStrategy, p)));
    }

    @PostMapping("/pairs")
    public ResponseEntity<JobDto> pairs(@RequestBody PairsRequest request) {
        if (blank(request.symbolA()) || blank(request.symbolB())) {
            throw new IllegalArgumentException("symbolA and symbolB are required");
        }
        return started(jobs.submit(
                JobKind.PAIRS,
                "Pairs " + request.symbolA().toUpperCase(Locale.ROOT) + "/"
                        + request.symbolB().toUpperCase(Locale.ROOT) + tf(request.timeframe()),
                request,
                p -> backtests.runPairs(request, p)));
    }

    @PostMapping("/leveraged")
    public ResponseEntity<JobDto> leveraged(@RequestBody LeveragedRequest request) {
        requireLeveraged(request);
        return started(jobs.submit(
                JobKind.LEVERAGED,
                request.strategyName() + " " + request.signalSymbol().toUpperCase(Locale.ROOT) + " -> "
                        + request.longSymbol().toUpperCase(Locale.ROOT) + "/"
                        + request.shortSymbol().toUpperCase(Locale.ROOT) + tf(request.timeframe()),
                request,
                p -> backtests.runLeveraged(request, p)));
    }

    /** Shared by the synchronous and the job endpoint. */
    static void requireLeveraged(LeveragedRequest request) {
        if (blank(request.strategyName())
                || blank(request.signalSymbol())
                || blank(request.longSymbol())
                || blank(request.shortSymbol())) {
            throw new IllegalArgumentException("strategyName, signalSymbol, longSymbol and shortSymbol are required");
        }
    }

    @PostMapping("/ensemble")
    public ResponseEntity<JobDto> ensemble(@RequestBody EnsembleRequest request) {
        int legs = request.strategyNames() == null ? 0 : request.strategyNames().size();
        String what = legs > 0
                ? "Ensemble of " + legs + " strateg" + (legs == 1 ? "y" : "ies")
                : "Ensemble of all enabled strategies";
        return started(jobs.submit(
                JobKind.ENSEMBLE,
                what + " · " + scope(request.symbols()) + tf(request.timeframe()),
                request,
                p -> ensemble.ensemble(request, p)));
    }

    @GetMapping("/active")
    public List<JobDto> active() {
        return jobs.active();
    }

    @GetMapping("/{id}")
    public JobDto get(@PathVariable String id) {
        return jobs.get(id);
    }

    @PostMapping("/{id}/cancel")
    public JobDto cancel(@PathVariable String id) {
        return jobs.cancel(id);
    }

    private ResponseEntity<JobDto> started(JobDto job) {
        return ResponseEntity.accepted().body(job);
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    private static String scope(List<String> symbols) {
        if (symbols == null || symbols.isEmpty()) {
            return "universe";
        }
        return symbols.size() <= 4 ? String.join(", ", symbols) : symbols.size() + " symbols";
    }

    private static String tf(String timeframe) {
        return blank(timeframe) || "AUTO".equalsIgnoreCase(timeframe) ? "" : " · " + timeframe;
    }
}
