package com.quant.finance.decision.controller;

import com.quant.finance.decision.autotrade.AutoTradeCommandEntity;
import com.quant.finance.decision.autotrade.AutoTradeConfigService;
import com.quant.finance.decision.autotrade.AutoTradeDtos.CommandDto;
import com.quant.finance.decision.autotrade.AutoTradeDtos.PageDto;
import com.quant.finance.decision.autotrade.AutoTradeDtos.StatusDto;
import com.quant.finance.decision.autotrade.AutoTradeJob;
import com.quant.finance.decision.autotrade.AutoTradeSettings;
import com.quant.finance.decision.autotrade.CommandLog;
import com.quant.finance.decision.autotrade.CommandSender;
import com.quant.finance.decision.autotrade.ExecutionEngineException;
import com.quant.finance.decision.autotrade.StrategyPlan;
import com.quant.finance.decision.autotrade.StrategyPlanService;
import com.quant.finance.decision.autotrade.TradeCommand;
import com.quant.finance.decision.dto.Dtos.SignalDto;
import com.quant.finance.decision.event.Actor;
import com.quant.finance.decision.event.Events.AutoTradeCommandEvent;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Switch the job that sends strategy signals to ExecutionEngine on or off, set what it may send, see what it sent, and forward one signal by hand. */
@RestController
@RequestMapping("/api/autotrade")
@Slf4j
@RequiredArgsConstructor
public class AutoTradeController {

    private final AutoTradeConfigService config;
    private final StrategyPlanService plan;
    private final AutoTradeJob job;
    private final CommandSender sender;
    private final CommandLog commands;
    private final ApplicationEventPublisher events;

    @GetMapping("/status")
    public StatusDto status() {
        return new StatusDto(config.current(), job.running(), job.lastRun(), job.tickSeconds(), session());
    }

    /** Saves the form fields (quantity, order type, time in force, strategies, symbols, limit); the switch is left as it is. */
    /** The session state; a status without it rather than none when the market hours can't be read. */
    private com.quant.finance.decision.autotrade.SessionGate.Status session() {
        try {
            return job.session();
        } catch (RuntimeException e) {
            log.warn("Auto-trading session state unavailable: {}", e.getMessage());
            return null;
        }
    }

    @PutMapping("/settings")
    public AutoTradeSettings putSettings(@RequestBody AutoTradeSettings settings) {
        log.info("PUT /autotrade/settings");
        return config.update(settings);
    }

    /** The strategy plan: which strategy runs on which tickers, for auto-trading and the plan backtest. */
    @GetMapping("/plan")
    public StrategyPlan plan() {
        return plan.current();
    }

    /**
     * Replaces the whole strategy plan. While it has an active row, auto-trading scans only its strategy-ticker pairs (from the next scan); an
     * empty plan hands the choice back to the settings' strategy and symbol lists.
     */
    @PutMapping("/plan")
    public StrategyPlan putPlan(@RequestBody StrategyPlan edited) {
        log.info(
                "PUT /autotrade/plan — {} row(s)",
                edited == null ? 0 : edited.assignments().size());
        return plan.replace(edited);
    }

    /** Switches the job on: only bars that complete from now on can trigger a command. Refused while ExecutionEngine is not configured. */
    @PostMapping("/enable")
    public AutoTradeSettings enable() {
        log.info("POST /autotrade/enable");
        return config.enable();
    }

    @PostMapping("/disable")
    public AutoTradeSettings disable() {
        log.info("POST /autotrade/disable");
        return config.disable();
    }

    @GetMapping("/commands")
    public PageDto<CommandDto> commands(
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "50") int size) {
        Page<AutoTradeCommandEntity> found = commands.page(page, size);
        return new PageDto<>(
                found.stream().map(CommandDto::of).toList(),
                found.getTotalElements(),
                found.getNumber(),
                found.getSize());
    }

    /** Sends one scanned LONG/SHORT signal now with the saved quantity and order type, whether or not the job is on. */
    @PostMapping("/forward")
    public Map<String, String> forward(@RequestBody SignalDto signal) {
        log.info("POST /autotrade/forward — {} {} {}", signal.signal(), signal.symbol(), signal.strategy());
        AutoTradeSettings settings = config.current();
        String reply;
        try {
            reply = sender.sendOrThrow(TradeCommand.of(signal, settings));
        } catch (ExecutionEngineException e) {
            events.publishEvent(manualForward(signal, settings, "FAILED", e.getMessage()));
            throw e;
        }
        events.publishEvent(manualForward(signal, settings, "SENT", reply));
        return Map.of(
                "status",
                "sent",
                "symbol",
                signal.symbol(),
                "strategy",
                signal.strategy(),
                "response",
                String.valueOf(reply));
    }

    /** The event for a signal forwarded by hand (here or from the Telegram bot). */
    public static AutoTradeCommandEvent manualForward(
            SignalDto signal, AutoTradeSettings settings, String status, String response) {
        return new AutoTradeCommandEvent(
                signal.strategy(),
                signal.symbol(),
                signal.timeframe(),
                "LONG".equalsIgnoreCase(signal.signal()) ? "BUY" : "SELL",
                settings.quantity(),
                settings.orderType().name(),
                settings.orderType() == AutoTradeSettings.OrderType.LMT ? signal.close() : null,
                status,
                response,
                true,
                Actor.current());
    }
}
