package com.quant.finance.decision.param;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.quant.finance.decision.config.ApplicationProperties;
import com.quant.finance.decision.config.DecisionParam;
import com.quant.finance.decision.telegram.TelegramSender;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

class ParamServiceTest {

    private final List<ParamRow> rows = new ArrayList<>();
    private final List<Object> published = new ArrayList<>();
    private final ApplicationProperties properties = new ApplicationProperties();
    private ParamStore store;
    private TelegramSender sender;
    private ParamService service;

    @BeforeEach
    void setUp() {
        properties.getAutotrade().setTickSeconds(60); // as application-prod.yml sets it
        store = mock(ParamStore.class);
        when(store.findByScope(ParamService.SCOPE)).thenAnswer(call -> List.copyOf(rows));
        doAnswer(call -> {
                    rows.removeIf(row -> row.key().equals(call.getArgument(1)));
                    rows.add(new ParamRow(
                            "DECISION", call.getArgument(1), call.getArgument(2), call.getArgument(4), null));
                    return null;
                })
                .when(store)
                .save(anyString(), anyString(), anyString(), any(), anyString());
        doAnswer(call -> rows.removeIf(row -> row.key().equals(call.getArgument(1))))
                .when(store)
                .delete(anyString(), anyString());
        ApplicationEventPublisher events = published::add;
        sender = mock(TelegramSender.class);
        service = new ParamService(store, properties, events);
        ReflectionTestUtils.setField(service, "sender", sender);
    }

    @Test
    void aRowIsWrittenIntoTheSettingsAndAnnouncedAsAnEvent() {
        rows.add(new ParamRow("DECISION", "autotrade.tickInterval", "30s", "admin", null));
        rows.add(new ParamRow("DECISION", "alpaca.timeframe", "1Day", "admin", null)); // not a parameter: ignored
        rows.add(new ParamRow("DECISION", "backtest.threads", "0", "admin", null)); // out of range: ignored

        service.refresh();

        assertThat(properties.getAutotrade().getTickSeconds()).isEqualTo(30);
        assertThat(properties.getBacktest().getThreads()).isEqualTo(50);
        assertThat(published).containsExactly(new ParamChangedEvent(DecisionParam.AUTOTRADE_TICK_INTERVAL, "30s"));
    }

    @Test
    void settingSavesTheCheckedValueAndResetGoesBackToTheStartupValue() {
        ParamDto set = service.set("backtest.threads", " 8 ", "admin");

        assertThat(set.value()).isEqualTo("8");
        assertThat(set.defaultValue()).isEqualTo("50");
        assertThat(set.overridden()).isTrue();
        assertThat(properties.getBacktest().getThreads()).isEqualTo(8);
        verify(sender).notify(contains("backtest.threads</b> changed by admin: 50 → 8"));

        ParamDto reset = service.reset("backtest.threads", "admin");

        assertThat(reset.value()).isEqualTo("50");
        assertThat(reset.overridden()).isFalse();
        assertThat(properties.getBacktest().getThreads()).isEqualTo(50);
        assertThat(published)
                .containsExactly(
                        new ParamChangedEvent(DecisionParam.BACKTEST_THREADS, "8"),
                        new ParamChangedEvent(DecisionParam.BACKTEST_THREADS, "50"));
    }

    @Test
    void aBadValueOrUnknownKeyIsRefusedAndNothingIsSaved() {
        assertThatThrownBy(() -> service.set("telegram.dailySummaryZone", "Mars/Olympus", "admin"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.set("alpaca.apiSecretKey", "x", "admin"))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("Parameter alpaca.apiSecretKey not found");
        verify(store, never()).save(anyString(), anyString(), anyString(), any(), anyString());
    }

    @Test
    void whenTheTableCantBeReadTheValuesInUseStay() {
        rows.add(new ParamRow("DECISION", "data.freshDays", "7", "admin", null));
        service.refresh();
        when(store.findByScope(any())).thenThrow(new DataAccessResourceFailureException("relation does not exist"));

        service.refresh();

        assertThat(properties.getData().getFreshDays()).isEqualTo(7);
        assertThat(service.list()).hasSize(12);
    }
}
