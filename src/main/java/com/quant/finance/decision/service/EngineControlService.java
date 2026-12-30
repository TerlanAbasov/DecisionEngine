package com.quant.finance.decision.service;

import com.quant.finance.decision.config.ApplicationProperties;
import com.quant.finance.decision.telegram.Html;
import com.quant.finance.decision.telegram.TelegramSender;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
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
 * outside this process. EngineUI has no backend of its own, so its deploy unit (application.engine.ui-deploy-service-name,
 * default deploy-engineui) is started from here too. There is no start: once this app is stopped nothing in it can answer.
 * Needs a passwordless sudoers rule for the service user, in /etc/sudoers.d/decision-engine:
 * {@code app ALL=(root) NOPASSWD: /usr/bin/systemctl restart decision-engine, /usr/bin/systemctl stop decision-engine,
 * /usr/bin/systemctl start --no-block deploy-decision-engine, /usr/bin/systemctl start --no-block deploy-engineui}.
 * Each call runs in the background: restart and stop end this process, so the caller is answered before systemctl runs.
 * A deploy is watched until it ends; if it fails, Telegram is told, with the end of its log (readable when the service
 * user is in the systemd-journal group).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class EngineControlService {

    private static final Duration DEPLOY_TIMEOUT = Duration.ofMinutes(40);
    private static final int LOG_LINES = 15;
    private static final int LOG_MAX_CHARS = 3000;

    private final ApplicationProperties properties;
    private final TelegramSender telegram;

    /** How often a running deploy unit is checked; shorter in tests. */
    Duration deployPoll = Duration.ofSeconds(5);

    /**
     * A deploy unit found inactive this long after it was started, without ever being seen running, finished between
     * two checks; before that it may simply not have started yet.
     */
    Duration fastFinishGrace = Duration.ofSeconds(60);

    public String serviceName() {
        return properties.getEngine().getServiceName();
    }

    public String deployServiceName() {
        return properties.getEngine().getDeployServiceName();
    }

    public String uiDeployServiceName() {
        return properties.getEngine().getUiDeployServiceName();
    }

    public void restart() {
        background("restart", () -> systemctl("restart", serviceName()));
    }

    public void stop() {
        background("stop", () -> systemctl("stop", serviceName()));
    }

    /**
     * Starts the deploy unit without waiting for it (--no-block): deploy.sh pulls main, builds and restarts this app, so it must not run
     * inside this process. Then watches the unit: a successful deploy with changes restarts this app (ending the watch); a failure is sent
     * to Telegram. Its output is in journalctl -u &lt;deploy unit&gt;.
     */
    public void deploy() {
        String unit = deployServiceName();
        background("deploy", () -> deployAndWatch(unit, null));
    }

    /**
     * Starts EngineUI's deploy unit (pull main, build, publish the static files) and watches it like {@link #deploy()}. This process
     * keeps running, so a success is reported to Telegram as well as a failure.
     */
    public void deployUi() {
        String unit = uiDeployServiceName();
        background(
                "deploy-ui",
                () -> deployAndWatch(unit, "✅ <b>EngineUI deployed</b> from latest main (" + Html.esc(unit) + ")."));
    }

    /**
     * Starts {@code unit} and waits for it to finish. A failure or a timeout goes to Telegram with the end of the log; a success sends
     * {@code successMessage}, or is only logged when it is null (a DecisionEngine deploy that changed something restarts this
     * process, so finishing at all means nothing was new).
     */
    void deployAndWatch(String unit, String successMessage) throws IOException, InterruptedException {
        String before = show(unit, "InvocationID");
        Exec start = systemctl("start", "--no-block", unit);
        if (start.exitCode() != 0) {
            notifyDeployFailed(
                    unit,
                    "could not be started (exit code " + start.exitCode()
                            + "). Check the sudoers rule for start --no-block " + unit + ".",
                    start.output());
            return;
        }
        Instant started = Instant.now();
        Instant deadline = started.plus(DEPLOY_TIMEOUT);
        String seen = null; // this run's invocation, once seen running
        while (Instant.now().isBefore(deadline)) {
            Thread.sleep(deployPoll.toMillis());
            String invocation = show(unit, "InvocationID");
            String state = show(unit, "ActiveState");
            boolean newRun = !invocation.isEmpty() && !invocation.equals(before);
            if ("activating".equals(state) || "active".equals(state) || "reloading".equals(state)) {
                if (newRun) {
                    seen = invocation;
                }
                continue; // running
            }
            if ("failed".equals(state)) {
                if (!newRun && seen == null) {
                    continue; // the previous run's failure: this one has not started yet
                }
                notifyDeployFailed(
                        unit,
                        "failed (" + show(unit, "Result") + "). The running version was not replaced.",
                        journalTail(newRun ? invocation : seen));
                return;
            }
            // inactive: a oneshot that ended well; systemd may already have dropped its invocation id
            boolean ran = seen != null || newRun;
            if (!ran && Duration.between(started, Instant.now()).compareTo(fastFinishGrace) < 0) {
                continue; // not started yet (or finished between two checks: settled once the grace is over)
            }
            String result = show(unit, "Result");
            if (!result.isEmpty() && !"success".equals(result)) {
                notifyDeployFailed(
                        unit,
                        "failed (" + result + "). The running version was not replaced.",
                        journalTail(newRun ? invocation : seen == null ? "" : seen));
                return;
            }
            if (successMessage == null) {
                log.info("{} finished without restarting this app: no new changes on main", unit);
            } else {
                log.info("{} finished successfully{}", unit, ran ? "" : " (too quickly to see it running)");
                telegram.notify(successMessage);
            }
            return;
        }
        notifyDeployFailed(
                unit,
                "is still running after " + DEPLOY_TIMEOUT.toMinutes() + " minutes.",
                journalTail(show(unit, "InvocationID")));
    }

    private void notifyDeployFailed(String unit, String what, String logTail) {
        log.error("Deploy {} {}\n{}", unit, what, logTail);
        String logBlock = logTail.isBlank() ? "" : "\n<pre>" + Html.esc(logTail) + "</pre>";
        telegram.notify("❌ <b>Deploy failed</b>: " + Html.esc(unit + " " + what) + logBlock + "\nFull log: "
                + Html.code("journalctl -u " + unit));
    }

    /** The end of one run's log; a hint instead when the service user may not read the journal. */
    private String journalTail(String invocation) {
        if (invocation.isEmpty()) {
            return "";
        }
        try {
            Exec journal = exec(List.of(
                    "journalctl",
                    "_SYSTEMD_INVOCATION_ID=" + invocation,
                    "-o",
                    "cat",
                    "-n",
                    String.valueOf(LOG_LINES),
                    "--no-pager"));
            String text = journal.output();
            if (journal.exitCode() != 0 || text.isBlank() || text.contains("insufficient permissions")) {
                return "(log not readable here: add the service user to the systemd-journal group)";
            }
            return text.length() > LOG_MAX_CHARS ? "…" + text.substring(text.length() - LOG_MAX_CHARS) : text;
        } catch (IOException e) {
            return "(could not read the log: " + e.getMessage() + ")";
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return "";
        }
    }

    /** One property of a unit ({@code systemctl show}); needs no sudo. Empty when it cannot be read. */
    private String show(String unit, String property) throws IOException, InterruptedException {
        Exec result = exec(List.of("/usr/bin/systemctl", "show", "-p", property, "--value", unit));
        return result.exitCode() == 0 ? result.output() : "";
    }

    /** Runs {@code sudo -n systemctl <args>} (-n: never prompt for a password) and logs what it printed. */
    private Exec systemctl(String... args) throws IOException, InterruptedException {
        String action = String.join(" ", args);
        log.warn("systemctl {} requested", action);
        List<String> command = new ArrayList<>(List.of("sudo", "-n", "/usr/bin/systemctl"));
        command.addAll(List.of(args));
        Exec result = exec(command);
        result.output().lines().forEach(line -> log.info("[SYSTEMCTL] {}", line));
        if (result.exitCode() == 0) {
            log.info("systemctl {} succeeded", action);
        } else {
            log.error("systemctl {} failed. Exit code: {}", action, result.exitCode());
        }
        return result;
    }

    /** Runs a command and returns its exit code and output; overridden in tests. */
    Exec exec(List<String> command) throws IOException, InterruptedException {
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        String output;
        try (InputStream in = process.getInputStream()) {
            output = new String(in.readAllBytes(), StandardCharsets.UTF_8).trim();
        }
        return new Exec(process.waitFor(), output);
    }

    record Exec(int exitCode, String output) {}

    private interface Task {
        void run() throws IOException, InterruptedException;
    }

    /**
     * Runs {@code task} on its own thread with the caller's log context, one second later so the HTTP / Telegram reply goes out before
     * systemd stops this process.
     */
    private void background(String name, Task task) {
        Map<String, String> logContext = MDC.getCopyOfContextMap();
        Thread worker = new Thread(
                () -> {
                    if (logContext != null) {
                        MDC.setContextMap(logContext);
                    }
                    try {
                        Thread.sleep(1000);
                        task.run();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    } catch (IOException e) {
                        log.error("systemctl {} could not run", name, e);
                        if ("deploy".equals(name)) {
                            notifyDeployFailed(deployServiceName(), "could not be started: " + e.getMessage(), "");
                        } else if ("deploy-ui".equals(name)) {
                            notifyDeployFailed(uiDeployServiceName(), "could not be started: " + e.getMessage(), "");
                        }
                    }
                },
                "systemctl-" + name);
        worker.setDaemon(false);
        worker.start();
    }
}
