package com.quant.finance.decision.controller;

import com.quant.finance.decision.service.EngineControlService;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Restart or stop this app's systemd unit (ADMIN only, see SecurityConfig). The answer goes out before the process ends. */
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
}
