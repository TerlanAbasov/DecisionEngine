package com.quant.finance.decision.service;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.quant.finance.decision.config.ApplicationProperties;
import com.quant.finance.decision.telegram.TelegramSender;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class EngineControlServiceTest {

    private static final String UNIT = "deploy-engineui";
    private static final String SUCCESS = "✅ EngineUI deployed";

    private TelegramSender telegram;
    private ScriptedService service;

    /** systemctl show answers the next line of the script for each property; start and journalctl answer at once. */
    static class ScriptedService extends EngineControlService {
        final Deque<String> invocations = new ArrayDeque<>();
        final Deque<String> states = new ArrayDeque<>();
        String result = "success";

        ScriptedService(TelegramSender telegram) {
            super(new ApplicationProperties(), telegram);
        }

        @Override
        Exec exec(List<String> command) {
            if (command.contains("show")) {
                String property = command.get(command.indexOf("-p") + 1);
                return switch (property) {
                    case "InvocationID" -> new Exec(0, next(invocations));
                    case "ActiveState" -> new Exec(0, next(states));
                    default -> new Exec(0, result);
                };
            }
            if (command.get(0).equals("journalctl")) {
                return new Exec(0, "npm ERR! build failed");
            }
            return new Exec(0, ""); // sudo systemctl start --no-block
        }

        /** The last answer repeats once the script runs out. */
        private static String next(Deque<String> script) {
            return script.size() > 1 ? script.removeFirst() : script.isEmpty() ? "" : script.peekFirst();
        }
    }

    @BeforeEach
    void setUp() {
        telegram = mock(TelegramSender.class);
        service = new ScriptedService(telegram);
        service.deployPoll = Duration.ofMillis(1);
        service.fastFinishGrace = Duration.ofMillis(200);
    }

    /** {@code before}: the invocation read before starting; then one (invocation, state) pair per check. */
    private void script(String before, List<String> invocations, List<String> states) {
        service.invocations.add(before);
        service.invocations.addAll(invocations);
        service.states.addAll(states);
    }

    @Test
    void aSuccessfulRunWhoseInvocationIdIsDroppedIsReportedAsDeployed() throws Exception {
        // the 30 Dec case: after success systemd showed no invocation id, and the watcher waited 40 minutes
        script("old", List.of("old", "new", "new", ""), List.of("inactive", "activating", "activating", "inactive"));

        service.deployAndWatch(UNIT, SUCCESS);

        verify(telegram).notify(SUCCESS);
    }

    @Test
    void aFailedRunIsReportedWithItsLog() throws Exception {
        script("old", List.of("new", "new"), List.of("activating", "failed"));
        service.result = "exit-code";

        service.deployAndWatch(UNIT, SUCCESS);

        ArgumentCaptor<String> message = ArgumentCaptor.forClass(String.class);
        verify(telegram).notify(message.capture());
        assertTrue(message.getValue().contains("failed (exit-code)"), message.getValue());
        assertTrue(message.getValue().contains("npm ERR! build failed"), message.getValue());
    }

    @Test
    void theLastRunsFailureIsNotTakenForThisOne() throws Exception {
        // the unit is still "failed" from before until this run starts; this run then succeeds
        script("old", List.of("old", "old", "new", ""), List.of("failed", "failed", "activating", "inactive"));

        service.deployAndWatch(UNIT, SUCCESS);

        verify(telegram).notify(SUCCESS);
    }

    @Test
    void aRunTooFastToSeeIsSettledAsDeployedAfterTheGrace() throws Exception {
        script("", List.of(""), List.of("inactive"));

        long start = System.nanoTime();
        service.deployAndWatch(UNIT, SUCCESS);

        verify(telegram).notify(SUCCESS);
        assertTrue(Duration.ofNanos(System.nanoTime() - start).compareTo(Duration.ofMillis(200)) >= 0);
    }

    @Test
    void aDecisionEngineDeployWithNothingNewSendsNothing() throws Exception {
        script("old", List.of("new", ""), List.of("activating", "inactive"));

        service.deployAndWatch("deploy-decision-engine", null);

        verify(telegram, never()).notify(anyString());
    }
}
