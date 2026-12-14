package com.quant.finance.decision.autotrade;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.quant.finance.decision.service.StrategyService;
import com.quant.finance.decision.telegram.MutableClock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class AutoTradePausesTest {

    private final List<AutoTradePauseEntity> rows = new ArrayList<>();
    private final List<LiveIncident> events = new ArrayList<>();
    private AutoTradePauses pauses;

    @BeforeEach
    void setUp() {
        AutoTradePauseRepository repo = mock(AutoTradePauseRepository.class);
        when(repo.findAll()).thenAnswer(i -> List.copyOf(rows));
        when(repo.findByKindAndName(anyString(), anyString())).thenAnswer(i -> rows.stream()
                .filter(r -> r.getKind().equals(i.getArgument(0)) && r.getName().equals(i.getArgument(1)))
                .findFirst());
        when(repo.save(any())).thenAnswer(i -> {
            rows.add(i.getArgument(0));
            return i.getArgument(0);
        });
        doAnswer(i -> rows.remove(i.<AutoTradePauseEntity>getArgument(0)))
                .when(repo)
                .delete(any());
        StrategyService strategies = mock(StrategyService.class);
        when(strategies.isStrategy("rsi")).thenReturn(true);
        pauses = new AutoTradePauses(
                repo, strategies, event -> events.add((LiveIncident) event), new MutableClock(Instant.EPOCH));
    }

    @Test
    void aPausedSymbolIsSkippedUntilResumedAndEachChangeIsRecorded() {
        assertThat(pauses.pause(AutoTradePauses.Kind.SYMBOL, " aapl ", "alice")).isEqualTo("AAPL");
        pauses.pause(AutoTradePauses.Kind.SYMBOL, "AAPL", "bob"); // already paused: nothing changes

        assertThat(pauses.symbolPaused("AAPL")).isTrue();
        assertThat(pauses.list()).extracting(AutoTradePauses.Pause::pausedBy).containsExactly("alice");

        assertThat(pauses.resume(AutoTradePauses.Kind.SYMBOL, "aapl", "alice")).isTrue();
        assertThat(pauses.resume(AutoTradePauses.Kind.SYMBOL, "aapl", "alice")).isFalse();
        assertThat(pauses.symbolPaused("AAPL")).isFalse();
        assertThat(events)
                .extracting(LiveIncident::detail)
                .containsExactly("Paused symbol AAPL by alice", "Resumed symbol AAPL by alice");
    }

    @Test
    void onlyKnownStrategiesAndValidSymbolsCanBePaused() {
        pauses.pause(AutoTradePauses.Kind.STRATEGY, "rsi", "alice");
        assertThat(pauses.strategyPaused("rsi")).isTrue();

        assertThatThrownBy(() -> pauses.pause(AutoTradePauses.Kind.STRATEGY, "nope", "alice"))
                .hasMessage("Unknown strategy: nope");
        assertThatThrownBy(() -> pauses.pause(AutoTradePauses.Kind.SYMBOL, "not a symbol", "alice"))
                .hasMessage("Invalid symbol: not a symbol");
        assertThat(Optional.of(rows.size())).contains(1);
    }
}
