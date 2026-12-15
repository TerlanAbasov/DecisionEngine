package com.quant.finance.decision.controller;

import com.quant.finance.decision.service.EngineControlService;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Restart, stop or deploy this app's systemd unit, or deploy EngineUI (ADMIN only, see SecurityConfig). The answer goes out before the
 * process ends.
 */
@RestController
@RequestMapping("/api/engine")
@Slf4j
@RequiredArgsConstructor
public class EngineController {

    private final EngineControlService engine;

    @PostMapping("/restart")
    public Map<String, String> restart() {
        log.info("POST /engine/restart");
        engine.restart();
        return Map.of("message", "Restarting " + engine.serviceName() + "...");
    }

    @PostMapping("/stop")
    public Map<String, String> stop() {
        log.info("POST /engine/stop");
        engine.stop();
        return Map.of("message", "Stopping " + engine.serviceName() + "...");
    }

    /** Starts the deploy unit (pull main, build, restart if anything changed); its output is in journalctl. */
    @PostMapping("/deploy")
    public Map<String, String> deploy() {
        log.info("POST /engine/deploy");
        engine.deploy();
        return Map.of(
                "message",
                "Deploying latest main via " + engine.deployServiceName()
                        + ": pull, build, restart if anything changed...");
    }

    /** Starts EngineUI's deploy unit (pull main, build, publish); Telegram is told when it ends. */
    @PostMapping("/deploy-ui")
    public Map<String, String> deployUi() {
        log.info("POST /engine/deploy-ui");
        engine.deployUi();
        return Map.of(
                "message",
                "Deploying EngineUI's latest main via " + engine.uiDeployServiceName()
                        + ". Telegram is told when it finishes; reload the page then.");
    }
}
