package com.quant.finance.decision.telegram;

import com.quant.finance.decision.auth.Role;
import com.quant.finance.decision.service.EngineControlService;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * /control (a button menu), /restart, /stop and /deploy: this app's systemd unit, for ADMIN accounts only and after a confirmation.
 */
@Component
@RequiredArgsConstructor
public class EngineCommands implements BotCommandSet {

    private final EngineControlService engine;

    @Override
    public List<BotCommandSpec> commands() {
        return List.of(
                BotCommandSpec.of(
                        "control",
                        "/control",
                        "Deploy, restart or stop DecisionEngine with buttons (ADMIN)",
                        this::control),
                BotCommandSpec.of("restart", "/restart", "Restart DecisionEngine (ADMIN)", this::restart),
                BotCommandSpec.of(
                        "stop", "/stop", "Stop DecisionEngine; start it again on the server (ADMIN)", this::stop),
                BotCommandSpec.of(
                        "deploy",
                        "/deploy",
                        "Pull main, build and restart DecisionEngine if it changed (ADMIN)",
                        this::deploy));
    }

    /** The buttons run /deploy, /restart and /stop, which ask for ✅ / ❌ before doing anything. */
    private BotReply control(BotRequest request) {
        requireAdmin(request);
        return BotReply.menu(
                "⚙️ <b>DecisionEngine</b> (" + Html.esc(engine.serviceName()) + ")\nWhat should it do?",
                List.of(List.of(
                        BotReply.command("🚀 Deploy main", "deploy"),
                        BotReply.command("🔄 Restart", "restart"),
                        BotReply.command("⏹ Stop", "stop"))));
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

    private BotReply deploy(BotRequest request) {
        requireAdmin(request);
        return BotReply.confirm("Deploy latest main to " + engine.serviceName(), () -> {
            engine.deploy();
            return "🚀 Deploying latest main via " + Html.bold(engine.deployServiceName())
                    + ": pull, build, then restart if anything changed. If it restarts, the bot is back a minute after"
                    + " the build. Output: <code>journalctl -u " + Html.esc(engine.deployServiceName()) + "</code>";
        });
    }

    private static void requireAdmin(BotRequest request) {
        if (request.role() != Role.ADMIN) {
            throw new IllegalStateException("Only an ADMIN account can restart, stop or deploy DecisionEngine.");
        }
    }
}
