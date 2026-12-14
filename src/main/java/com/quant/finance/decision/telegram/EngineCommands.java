package com.quant.finance.decision.telegram;

import com.quant.finance.decision.auth.Role;
import com.quant.finance.decision.service.EngineControlService;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** /restart and /stop: this app's systemd unit, for ADMIN accounts only and after a confirmation. */
@Component
@RequiredArgsConstructor
public class EngineCommands implements BotCommandSet {

    private final EngineControlService engine;

    @Override
    public List<BotCommandSpec> commands() {
        return List.of(
                BotCommandSpec.of("restart", "/restart", "Restart DecisionEngine (ADMIN)", this::restart),
                BotCommandSpec.of(
                        "stop", "/stop", "Stop DecisionEngine; start it again on the server (ADMIN)", this::stop));
    }

    private BotReply restart(BotRequest request) {
        requireAdmin(request);
        return BotReply.confirm("Restart " + engine.serviceName(), () -> {
            engine.restart();
            return "🔄 Restarting " + Html.bold(engine.serviceName()) + "… the bot is back in about a minute.";
        });
    }

    private BotReply stop(BotRequest request) {
        requireAdmin(request);
        return BotReply.confirm("Stop " + engine.serviceName(), () -> {
            engine.stop();
            return "⏹ Stopping " + Html.bold(engine.serviceName())
                    + ". The bot and EngineUI's DecisionEngine features stay down until it is started on the server.";
        });
    }

    private static void requireAdmin(BotRequest request) {
        if (request.role() != Role.ADMIN) {
            throw new IllegalStateException("Only an ADMIN account can restart or stop DecisionEngine.");
        }
    }
}
