package com.quant.finance.decision.autotrade;

import com.quant.finance.decision.autotrade.CommandSender.SendResult;
import com.quant.finance.decision.event.Actor;
import com.quant.finance.decision.event.Events.AutoTradeCommandEvent;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/**
 * Sends the commands for a run's flips, one at a time. Before each one it checks the job is still switched on and that the bar has no command yet,
 * and it writes the command down before sending, so nothing goes out twice. Whatever ExecutionEngine answers is recorded; nothing is retried.
 */
@Component
@Slf4j
@RequiredArgsConstructor
class CommandForwarder {

    /** How many commands ended each way. */
    record Outcome(int sent, int rejected, int failed, int skipped) {}

    private final AutoTradeConfigService config;
    private final CommandLog commands;
    private final CommandSender sender;
    private final ApplicationEventPublisher events;
    private final SessionGate gate;

    Outcome forward(List<Flip> flips) {
        int sent = 0;
        int rejected = 0;
        int failed = 0;
        int skipped = 0;
        int attempts = 0;
        List<Flip> ordered = flips.stream()
                .sorted(Comparator.comparing(Flip::symbol).thenComparing(Flip::strategy))
                .toList();
        for (int i = 0; i < ordered.size(); i++) {
            Flip flip = ordered.get(i);
            AutoTradeSettings settings = config.current();
            if (!settings.enabled()) {
                log.info("Auto-trading was switched off: {} command(s) not sent", ordered.size() - i);
                break;
            }
            SessionGate.Decision decision = gate.check(settings, flip);
            if (!decision.allowed()) {
                // recorded so the bar is never sent later, but not announced: overnight that was a stream of messages
                if (commands.record(flip, settings, CommandStatus.SKIPPED, decision.reason())
                        .isPresent()) {
                    skipped++;
                    gate.held();
                    log.info(
                            "Auto-trading: {} {} {} held: {}",
                            flip.side(),
                            flip.symbol(),
                            flip.strategy(),
                            decision.reason());
                }
                continue;
            }
            if (attempts >= settings.maxCommandsPerRun()) {
                String reason = "Over the limit of " + settings.maxCommandsPerRun() + " commands per run";
                if (commands.record(flip, settings, CommandStatus.SKIPPED, reason)
                        .isPresent()) {
                    skipped++;
                    publish(flip, settings, CommandStatus.SKIPPED, reason);
                }
                continue;
            }
            Optional<AutoTradeCommandEntity> row = commands.record(flip, settings, CommandStatus.PENDING, null);
            if (row.isEmpty()) {
                continue; // this bar already has its command
            }
            attempts++;

            SendResult result = sender.send(TradeCommand.of(flip, settings).withOutsideRth(decision.outsideRth()));
            commands.finish(row.get(), result);
            publish(flip, settings, result.status(), result.message());
            switch (result.status()) {
                case SENT -> sent++;
                case REJECTED -> rejected++;
                case IGNORED -> skipped++; // nothing to do: already holding that side
                default -> failed++;
            }
        }
        return new Outcome(sent, rejected, failed, skipped);
    }

    private void publish(Flip flip, AutoTradeSettings settings, CommandStatus status, String response) {
        events.publishEvent(new AutoTradeCommandEvent(
                flip.strategy(),
                flip.symbol(),
                flip.timeframe().name(),
                flip.side().name(),
                settings.quantity(),
                settings.orderType().name(),
                settings.orderType() == AutoTradeSettings.OrderType.LMT ? flip.close() : null,
                status.name(),
                response,
                false,
                Actor.SYSTEM));
    }
}
