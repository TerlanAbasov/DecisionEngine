package com.quant.finance.decision.telegram;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import com.quant.finance.decision.auth.Role;
import com.quant.finance.decision.service.EngineControlService;
import java.util.List;
import org.junit.jupiter.api.Test;

class EngineCommandsTest {

    private final EngineControlService engine = mock(EngineControlService.class);
    private final EngineCommands commands = new EngineCommands(engine);

    private BotReply run(String name, Role role) {
        BotCommandSpec spec = commands.commands().stream()
                .filter(command -> command.name().equals(name))
                .findFirst()
                .orElseThrow();
        return spec.run().apply(new BotRequest(name, List.of(), "1", 42, "alice", role));
    }

    @Test
    void deployUiAsksFirstThenStartsTheEngineUiDeploy() {
        when(engine.uiDeployServiceName()).thenReturn("deploy-engineui");

        BotReply reply = run("deployui", Role.ADMIN);

        assertThat(reply.confirmDescription()).isEqualTo("Deploy latest main to EngineUI");
        verify(engine, never()).deployUi();
        assertThat(reply.action().get()).contains("deploy-engineui");
        verify(engine).deployUi();
    }

    @Test
    void onlyAdminsMayDeployTheUi() {
        assertThatThrownBy(() -> run("deployui", Role.USER)).isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(engine);
    }

    @Test
    void theControlMenuOffersTheUiDeploy() {
        when(engine.serviceName()).thenReturn("decision-engine");

        BotReply menu = run("control", Role.ADMIN);

        assertThat(menu.buttons().stream().flatMap(List::stream).map(button -> button.text()))
                .contains("🖥 Deploy UI");
    }
}
