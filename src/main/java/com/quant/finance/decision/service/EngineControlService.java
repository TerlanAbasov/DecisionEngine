package com.quant.finance.decision.service;

import com.quant.finance.decision.config.ApplicationProperties;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;

/**
 * Restarts and stops this app's systemd unit (application.engine.service-name, default decision-engine). There is no
 * start: once this app is stopped nothing in it can answer. Needs a passwordless sudoers rule for the service user,
 * in /etc/sudoers.d/decision-engine:
 * {@code app ALL=(root) NOPASSWD: /usr/bin/systemctl restart decision-engine, /usr/bin/systemctl stop decision-engine}.
 * Each call runs in the background: both actions end this process, so the caller is answered before systemctl runs.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class EngineControlService {

    private final ApplicationProperties properties;

    public String serviceName() {
        return properties.getEngine().getServiceName();
    }

    public void restart() {
        systemctl("restart");
    }

    public void stop() {
        systemctl("stop");
    }

    private void systemctl(String action) {
        String unit = serviceName();
        log.warn("systemctl {} {} requested", action, unit);
        Map<String, String> logContext = MDC.getCopyOfContextMap();
        Thread worker = new Thread(
                () -> {
                    if (logContext != null) {
                        MDC.setContextMap(logContext);
                    }
                    run(action, unit);
                },
                "systemctl-" + action);
        worker.setDaemon(false);
        worker.start();
    }

    private void run(String action, String unit) {
        try {
            // give the HTTP / Telegram reply a moment to go out before systemd stops this process
            Thread.sleep(1000);
            // -n: never prompt for a password; fail at once if the sudoers rule is missing
            ProcessBuilder pb = new ProcessBuilder("sudo", "-n", "/usr/bin/systemctl", action, unit);
            pb.redirectErrorStream(true);
            Process process = pb.start();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    log.info("[SYSTEMCTL] {}", line);
                }
            }
            int exitCode = process.waitFor();
            if (exitCode == 0) {
                log.info("systemctl {} {} succeeded", action, unit);
            } else {
                log.error("systemctl {} {} failed. Exit code: {}", action, unit, exitCode);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException e) {
            log.error("systemctl {} {} could not run", action, unit, e);
        }
    }
}
