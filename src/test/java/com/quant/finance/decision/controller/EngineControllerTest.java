package com.quant.finance.decision.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import com.quant.finance.decision.service.EngineControlService;
import org.junit.jupiter.api.Test;

class EngineControllerTest {

    @Test
    void deployUiStartsTheEngineUiDeployAndSaysWhichUnit() {
        EngineControlService engine = mock(EngineControlService.class);
        when(engine.uiDeployServiceName()).thenReturn("deploy-engineui");

        String message = new EngineController(engine).deployUi().get("message");

        verify(engine).deployUi();
        assertThat(message).contains("deploy-engineui");
    }
}
