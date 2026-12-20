package com.quant.finance.decision.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

import com.quant.finance.decision.config.ApplicationProperties;
import com.quant.finance.decision.telegram.TelegramSender;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The deploy watcher against a scripted systemctl: what is run, and what Telegram hears. */
class EngineControlServiceDeployTest {

    private final TelegramSender telegram = mock(TelegramSender.class);
    private final List<String> commands = new ArrayList<>();

    /** systemctl that starts the unit and then reports it finished with {@code result}. */
    private EngineControlService service(int startExitCode, String result) {
        EngineControlService service = new EngineControlService(new ApplicationProperties(), telegram) {
            private int invocationReads;

            @Override
            Exec exec(List<String> command) {
                String line = String.join(" ", command);
                commands.add(line);
                if (line.contains("start --no-block")) {
                    return new Exec(startExitCode, startExitCode == 0 ? "" : "sudo: a password is required");
                }
                if (line.contains("InvocationID")) {
                    return new Exec(0, invocationReads++ == 0 ? "old" : "new");
                }
                if (line.contains("ActiveState")) {
                    return new Exec(0, "inactive");
                }
                if (line.contains("Result")) {
                    return new Exec(0, result);
                }
                if (line.startsWith("journalctl")) {
                    return new Exec(0, "npm ERR! build failed");
                }
                return new Exec(1, "");
            }
        };
        service.deployPoll = Duration.ofMillis(1);
        return service;
    }

    @Test
    void engineUiUnitDefaultsToDeployEngineui() {
        assertThat(new EngineControlService(new ApplicationProperties(), telegram).uiDeployServiceName())
                .isEqualTo("deploy-engineui");
    }

    @Test
    void aSuccessfulUiDeployIsAnnounced() throws Exception {
        service(0, "success").deployAndWatch("deploy-engineui", "✅ EngineUI deployed");

        assertThat(commands).contains("sudo -n /usr/bin/systemctl start --no-block deploy-engineui");
        verify(telegram).notify("✅ EngineUI deployed");
    }

    @Test
    void aSuccessfulDecisionEngineDeployStaysQuiet() throws Exception {
        service(0, "success").deployAndWatch("deploy-decision-engine", null);

        verify(telegram, never()).notify(anyString());
    }

    @Test
    void aFailedUiDeploySendsTheEndOfItsLog() throws Exception {
        service(0, "exit-code").deployAndWatch("deploy-engineui", "✅ EngineUI deployed");

        verify(telegram)
                .notify(argThat((String html) -> html.contains("Deploy failed")
                        && html.contains("deploy-engineui")
                        && html.contains("npm ERR! build failed")));
        verify(telegram, never()).notify("✅ EngineUI deployed");
    }

    @Test
    void aMissingSudoersRuleIsReported() throws Exception {
        service(1, "success").deployAndWatch("deploy-engineui", "✅ EngineUI deployed");

        verify(telegram)
                .notify(argThat((String html) -> html.contains("could not be started")
                        && html.contains("sudoers rule for start --no-block deploy-engineui")));
    }
}
