package com.quant.finance.decision.telegram;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.quant.finance.decision.auth.Role;
import com.quant.finance.decision.autotrade.AutoTradeCommandRepository;
import com.quant.finance.decision.autotrade.AutoTradeConfigService;
import com.quant.finance.decision.autotrade.AutoTradeJob;
import com.quant.finance.decision.autotrade.AutoTradePauses;
import com.quant.finance.decision.autotrade.IbkrLiveFeed;
import com.quant.finance.decision.autotrade.LiveDataSource;
import com.quant.finance.decision.autotrade.LiveEventLog;
import com.quant.finance.decision.autotrade.LiveRepairs;
import com.quant.finance.decision.config.ApplicationProperties;
import com.quant.finance.decision.data.MarketDataChannel;
import com.quant.finance.decision.data.MarketDataSettings;
import com.quant.finance.decision.data.MarketDataSettingsService;
import com.quant.finance.decision.service.StrategyService;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class LiveCommandsTest {

    private final AutoTradePauses pauses = mock(AutoTradePauses.class);
    private final LiveRepairs repairs = mock(LiveRepairs.class);
    private final MarketDataSettingsService marketData = mock(MarketDataSettingsService.class);
    private final Map<String, BotCommandSpec> commands = new LiveCommands(
                    mock(IbkrLiveFeed.class),
                    mock(AutoTradeJob.class),
                    mock(AutoTradeConfigService.class),
                    pauses,
                    repairs,
                    mock(LiveEventLog.class),
                    marketData,
                    mock(LiveDataSource.class),
                    mock(StrategyService.class),
                    mock(AutoTradeCommandRepository.class),
                    mock(TelegramSender.class),
                    new ButtonCommands(),
                    new ApplicationProperties(),
                    new MutableClock(Instant.EPOCH))
            .commands().stream().collect(Collectors.toMap(BotCommandSpec::name, Function.identity()));

    private BotReply run(String command, Role role, String... args) {
        return commands.get(command).run().apply(new BotRequest(command, List.of(args), "1", 1, "alice", role));
    }

    @Test
    void pausingAStrategyAsksFirstAndKeepsNamesWithSpaces() {
        when(pauses.pause(AutoTradePauses.Kind.STRATEGY, "mean reversion", "alice"))
                .thenReturn("mean reversion");

        BotReply reply = run("pause", Role.USER, "strategy", "mean", "reversion");

        assertThat(reply.needsConfirmation()).isTrue();
        verify(pauses, never()).pause(AutoTradePauses.Kind.STRATEGY, "mean reversion", "alice");
        assertThat(reply.action().get()).contains("Paused strategy <b>mean reversion</b>");
        verify(pauses).pause(AutoTradePauses.Kind.STRATEGY, "mean reversion", "alice");
        assertThatThrownBy(() -> run("pause", Role.USER, "everything", "now")).hasMessageStartingWith("Usage:");
    }

    @Test
    void repairsAndChannelSwitchesNeedAdmin() {
        assertThatThrownBy(() -> run("topup", Role.USER, "AAPL")).hasMessageContaining("Only an ADMIN");
        assertThatThrownBy(() -> run("resubscribe", Role.USER, "AAPL")).hasMessageContaining("Only an ADMIN");
        assertThatThrownBy(() -> run("channel", Role.USER, "ibkr")).hasMessageContaining("Only an ADMIN");

        when(marketData.current())
                .thenReturn(new MarketDataSettings(MarketDataChannel.ALPACA, MarketDataChannel.ALPACA, null, null));
        BotReply reply = run("channel", Role.ADMIN, "ibkr");
        assertThat(reply.needsConfirmation()).isTrue();
        reply.action().get();
        verify(marketData).update(MarketDataChannel.ALPACA, MarketDataChannel.IBKR);
    }
}
