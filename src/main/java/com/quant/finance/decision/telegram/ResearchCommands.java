package com.quant.finance.decision.telegram;

import static com.quant.finance.decision.telegram.Html.bold;
import static com.quant.finance.decision.telegram.Html.code;
import static com.quant.finance.decision.telegram.Html.esc;

import com.quant.finance.decision.domain.JobKind;
import com.quant.finance.decision.dto.Dtos.BacktestRequest;
import com.quant.finance.decision.dto.Dtos.JobDto;
import com.quant.finance.decision.dto.Dtos.StrategyDto;
import com.quant.finance.decision.job.BacktestJobService;
import com.quant.finance.decision.service.BacktestService;
import com.quant.finance.decision.service.StrategyService;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** /strategies, /strategy, /backtest, /job, /canceljob. */
@Component
@RequiredArgsConstructor
public class ResearchCommands implements BotCommandSet {

    static final int DEFAULT_BACKTEST_DAYS = 365;

    private final StrategyService strategies;
    private final BacktestJobService jobs;
    private final BacktestService backtests;
    private final Clock clock;

    @Override
    public List<BotCommandSpec> commands() {
        return List.of(
                BotCommandSpec.of("strategies", "/strategies", "Enabled strategies", this::list),
                BotCommandSpec.of("strategy", "/strategy NAME on|off", "Enable or disable a strategy", this::toggle),
                BotCommandSpec.of(
                        "backtest", "/backtest STRATEGY [days]", "Backtest a strategy on the universe", this::backtest),
                BotCommandSpec.of("job", "/job [ID]", "The running (or given) backtest job", this::job),
                BotCommandSpec.of("canceljob", "/canceljob [ID]", "Cancel the running backtest", this::cancel));
    }

    private BotReply list(BotRequest request) {
        List<StrategyDto> all = strategies.list(false);
        List<StrategyDto> enabled = all.stream().filter(StrategyDto::enabled).toList();
        String names = enabled.stream()
                .map(s ->
                        code(s.name()) + (s.recommendedTimeframe() == null ? "" : " " + esc(s.recommendedTimeframe())))
                .collect(Collectors.joining("\n"));
        return BotReply.text("<b>" + enabled.size() + " of " + all.size() + " strategies enabled</b>\n" + names);
    }

    private BotReply toggle(BotRequest request) {
        String usage = "/strategy NAME on|off";
        String name = request.required(0, usage);
        boolean on = BotArgs.onOff(request.arg(1), usage);
        if (!strategies.isStrategy(name)) {
            throw new IllegalArgumentException("Unknown strategy: " + name + " (see /strategies)");
        }
        return BotReply.confirm((on ? "Enable" : "Disable") + " strategy " + name, () -> {
            strategies.setEnabled(name, on);
            return (on ? "✅ Enabled " : "⏸ Disabled ") + code(name) + ".";
        });
    }

    private BotReply backtest(BotRequest request) {
        String usage = "/backtest STRATEGY [days]";
        String name = request.required(0, usage);
        if (!strategies.isStrategy(name)) {
            throw new IllegalArgumentException("Unknown strategy: " + name + " (see /strategies)");
        }
        int days = BotArgs.intArg(request.arg(1), DEFAULT_BACKTEST_DAYS, 1, 3650, "days");
        LocalDate end = LocalDate.now(clock);
        BacktestRequest backtest = new BacktestRequest(
                name,
                null,
                end.minusDays(days),
                end,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null);
        return BotReply.confirm("Backtest " + name + " on the universe over the last " + days + " days", () -> {
            JobDto job = jobs.submit(
                    JobKind.RUN,
                    name + " · universe · " + days + "d (telegram)",
                    backtest,
                    p -> backtests.run(backtest, p));
            return "🧪 Backtest started: " + bold(job.title()) + "\nJob " + code(job.id())
                    + "\nYou'll get a message when it ends. Progress: /job";
        });
    }

    private BotReply job(BotRequest request) {
        JobDto job = request.arg(0) != null
                ? jobs.get(request.arg(0))
                : jobs.active().stream().findFirst().orElse(null);
        if (job == null) {
            return BotReply.text("No backtest is running.");
        }
        return BotReply.text(
                "🧪 " + bold(job.title()) + "\n" + esc(job.status().toLowerCase(Locale.ROOT)) + " · " + job.percent()
                        + "% · " + TelegramNotifier.duration(job.elapsedMs())
                        + (job.error() == null ? "" : "\n" + esc(job.error())) + "\nJob " + code(job.id()));
    }

    private BotReply cancel(BotRequest request) {
        JobDto job = request.arg(0) != null
                ? jobs.get(request.arg(0))
                : jobs.active().stream().findFirst().orElse(null);
        if (job == null || !"RUNNING".equals(job.status())) {
            return BotReply.text("No backtest is running.");
        }
        return BotReply.confirm("Cancel backtest " + job.title(), () -> {
            JobDto after = jobs.cancel(job.id());
            return "🚫 Cancel requested for " + bold(after.title()) + ". It stops at its next safe point.";
        });
    }
}
