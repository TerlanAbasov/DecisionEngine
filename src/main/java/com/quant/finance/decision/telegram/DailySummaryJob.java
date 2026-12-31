package com.quant.finance.decision.telegram;

import static com.quant.finance.decision.telegram.Html.bold;
import static com.quant.finance.decision.telegram.Html.esc;

import com.quant.finance.decision.autotrade.AutoTradeCommandEntity;
import com.quant.finance.decision.autotrade.AutoTradeCommandRepository;
import com.quant.finance.decision.autotrade.AutoTradeConfigService;
import com.quant.finance.decision.autotrade.AutoTradeSettings;
import com.quant.finance.decision.autotrade.LiveEventEntity;
import com.quant.finance.decision.autotrade.LiveEventLog;
import com.quant.finance.decision.autotrade.SignalDelay;
import com.quant.finance.decision.config.ApplicationProperties;
import com.quant.finance.decision.data.MarketDataService;
import com.quant.finance.decision.dto.Dtos.SymbolCoverageDto;
import jakarta.annotation.PreDestroy;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.scheduling.support.CronTrigger;
import org.springframework.stereotype.Component;

/** Once a day (application.telegram.daily-summary-cron, in daily-summary-zone): what auto-trading did today, jobs, alerts and stale data. */
@Slf4j
@Component
public class DailySummaryJob {

    private static final int MAX_STALE_LISTED = 15;

    private final TelegramSender sender;
    private final DailyCounters counters;
    private final AutoTradeConfigService autoTrade;
    private final AutoTradeCommandRepository commands;
    private final MarketDataService marketData;
    private final LiveEventLog liveEvents;
    private final ApplicationProperties properties;
    private final Clock clock;
    /** The next summary; replaced when its time changes. */
    private volatile java.util.concurrent.ScheduledFuture<?> next;

    private final ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();

    public DailySummaryJob(
            TelegramSender sender,
            DailyCounters counters,
            AutoTradeConfigService autoTrade,
            AutoTradeCommandRepository commands,
            MarketDataService marketData,
            LiveEventLog liveEvents,
            ApplicationProperties properties,
            Clock clock) {
        this.liveEvents = liveEvents;
        this.sender = sender;
        this.counters = counters;
        this.autoTrade = autoTrade;
        this.commands = commands;
        this.marketData = marketData;
        this.properties = properties;
        this.clock = clock;
        scheduler.setPoolSize(1);
        scheduler.setThreadNamePrefix("daily-summary-");
        scheduler.setDaemon(true);
    }

    @EventListener(ApplicationReadyEvent.class)
    void start() {
        ApplicationProperties.Telegram telegram = properties.getTelegram();
        if (!telegram.isEnabled()) {
            return;
        }
        scheduler.initialize();
        schedule();
    }

    private synchronized void schedule() {
        if (next != null) {
            next.cancel(false);
        }
        String cron = properties.getTelegram().getDailySummaryCron();
        next = scheduler.schedule(this::send, new CronTrigger(cron, zone()));
        log.info("Telegram daily summary at '{}' {}", cron, zone());
    }

    /** app_param telegram.dailySummaryTime or dailySummaryZone changed: the next summary follows the new time. */
    @EventListener
    void onParamChanged(com.quant.finance.decision.param.ParamChangedEvent event) {
        boolean timing = event.param() == com.quant.finance.decision.config.DecisionParam.TELEGRAM_DAILY_SUMMARY_TIME
                || event.param() == com.quant.finance.decision.config.DecisionParam.TELEGRAM_DAILY_SUMMARY_ZONE;
        if (timing && next != null) {
            schedule();
        }
    }

    @PreDestroy
    void shutdown() {
        scheduler.shutdown();
    }

    void send() {
        try {
            sender.notify(summary());
            counters.reset();
        } catch (RuntimeException e) {
            log.error("Telegram daily summary failed", e);
        }
    }

    String summary() {
        ZoneId zone = zone();
        LocalDate today = LocalDate.now(clock.withZone(zone));
        AutoTradeSettings settings = autoTrade.current();
        List<AutoTradeCommandEntity> todays = commands.findByCreatedAtGreaterThanEqual(
                today.atStartOfDay(zone).toInstant());
        Map<String, Long> byStatus = new TreeMap<>(todays.stream()
                .collect(Collectors.groupingBy(AutoTradeCommandEntity::getStatus, Collectors.counting())));

        StringBuilder out = new StringBuilder("📊 <b>Daily summary</b> · ")
                .append(esc(today))
                .append("\n\n");
        out.append("Auto-trading: ")
                .append(settings.enabled() ? "<b>ON</b>" : "<b>OFF</b>")
                .append('\n');
        out.append("Commands today: ").append(todays.size());
        if (!byStatus.isEmpty()) {
            out.append(" (")
                    .append(byStatus.entrySet().stream()
                            .map(e -> esc(e.getKey().toLowerCase(Locale.ROOT)) + " " + e.getValue())
                            .collect(Collectors.joining(", ")))
                    .append(')');
        }
        out.append('\n');
        Double median = SignalDelay.median(
                todays.stream().filter(c -> "SENT".equals(c.getStatus())).toList());
        if (median != null) {
            out.append("Median delay bar close → command: ")
                    .append(esc(String.format(Locale.ROOT, "%.1f s", median)))
                    .append('\n');
        }
        out.append("Live data incidents: ")
                .append(incidents(today.atStartOfDay(zone).toInstant()))
                .append('\n');
        out.append("Backtests: ")
                .append(counters.jobsCompleted.get())
                .append(" completed, ")
                .append(counters.jobsFailed.get())
                .append(" failed\n");
        out.append("Watched signals: ").append(counters.watchedFlips.get()).append('\n');
        out.append("Alpaca errors: ").append(counters.alpacaErrors.get()).append('\n');
        out.append("Failed logins: ").append(counters.failedLogins.get()).append('\n');

        List<String> stale = staleSymbols();
        if (stale == null) {
            out.append("Market data: could not be checked\n");
        } else if (stale.isEmpty()) {
            out.append("Market data: all symbols fresh\n");
        } else {
            out.append("Stale market data: ")
                    .append(bold(stale.size()))
                    .append(" symbol(s): ")
                    .append(esc(String.join(", ", stale.subList(0, Math.min(MAX_STALE_LISTED, stale.size())))))
                    .append(stale.size() > MAX_STALE_LISTED ? ", …" : "")
                    .append('\n');
        }
        return out.toString();
    }

    /** Today's live incidents by kind, or "none" ("could not be read" when the table can't be read). */
    private String incidents(java.time.Instant since) {
        try {
            Map<String, Long> byKind = new TreeMap<>(liveEvents.since(since).stream()
                    .filter(e -> !"PAUSE".equals(e.getKind()) && !"REPAIR".equals(e.getKind()))
                    .collect(Collectors.groupingBy(LiveEventEntity::getKind, Collectors.counting())));
            return byKind.isEmpty()
                    ? "none"
                    : esc(byKind.entrySet().stream()
                            .map(e -> e.getKey().toLowerCase(Locale.ROOT) + " " + e.getValue())
                            .collect(Collectors.joining(", ")));
        } catch (RuntimeException e) {
            log.warn("Telegram daily summary: live incidents could not be read: {}", e.toString());
            return "could not be read";
        }
    }

    private List<String> staleSymbols() {
        try {
            return marketData.coverage().stream()
                    .filter(c -> !c.fresh())
                    .map(SymbolCoverageDto::symbol)
                    .sorted()
                    .toList();
        } catch (RuntimeException e) {
            log.warn("Daily summary: coverage check failed: {}", e.getMessage());
            return null;
        }
    }

    private ZoneId zone() {
        return ZoneId.of(properties.getTelegram().getDailySummaryZone());
    }
}
