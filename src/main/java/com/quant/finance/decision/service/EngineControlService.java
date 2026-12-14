package com.quant.finance.decision.service;

import com.quant.finance.decision.config.ApplicationProperties;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;

/**
 * Restarts and stops this app's systemd unit (application.engine.service-name, default decision-engine), and deploys by
 * starting the oneshot unit application.engine.deploy-service-name (default deploy-decision-engine), which runs deploy.sh
 * outside this process. There is no start: once this app is stopped nothing in it can answer. Needs a passwordless
 * sudoers rule for the service user, in /etc/sudoers.d/decision-engine:
 * {@code app ALL=(root) NOPASSWD: /usr/bin/systemctl restart decision-engine, /usr/bin/systemctl stop decision-engine,
 * /usr/bin/systemctl start --no-block deploy-decision-engine}.
 * Each call runs in the background: restart and stop end this process, so the caller is answered before systemctl runs.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class EngineControlService {

    private final ApplicationProperties properties;

    public String serviceName() {
        return properties.getEngine().getServiceName();
    }

    public String deployServiceName() {
        return properties.getEngine().getDeployServiceName();
    }

    public void restart() {
        systemctl("restart", serviceName());
    }

    public void stop() {
        systemctl("stop", serviceName());
    }

    /**
     * Starts the deploy unit without waiting for it (--no-block): deploy.sh pulls main, builds and restarts this app, so it must not run
     * inside this process. Its output is in journalctl -u &lt;deploy unit&gt;.
     */
    public void deploy() {
        systemctl("start", "--no-block", deployServiceName());
    }

    /** Runs {@code sudo -n systemctl <args>} on a background thread. */
    private void systemctl(String... args) {
        String action = String.join(" ", args);
        log.warn("systemctl {} requested", action);
        Map<String, String> logContext = MDC.getCopyOfContextMap();
        Thread worker = new Thread(
                () -> {
                    if (logContext != null) {
                        MDC.setContextMap(logContext);
                    }
                    run(action, args);
                },
                "systemctl-" + args[0]);
        worker.setDaemon(false);
        worker.start();
    }

    private void run(String action, String... args) {
        try {
            // give the HTTP / Telegram reply a moment to go out before systemd stops this process
            Thread.sleep(1000);
            // -n: never prompt for a password; fail at once if the sudoers rule is missing
            List<String> command = new ArrayList<>(List.of("sudo", "-n", "/usr/bin/systemctl"));
            command.addAll(List.of(args));
            ProcessBuilder pb = new ProcessBuilder(command);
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
                log.info("systemctl {} succeeded", action);
            } else {
                log.error("systemctl {} failed. Exit code: {}", action, exitCode);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException e) {
            log.error("systemctl {} could not run", action, e);
        }
    }
}
