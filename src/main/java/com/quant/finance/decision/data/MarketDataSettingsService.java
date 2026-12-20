package com.quant.finance.decision.data;

import com.quant.finance.decision.client.ExecutionEngineClient;
import com.quant.finance.decision.event.Actor;
import feign.FeignException;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * Loads and saves the market-data channel settings (one row) and hands out the history client of the chosen backtest
 * channel. Changes apply from the next read, without a restart.
 */
@Service
@Slf4j
public class MarketDataSettingsService {

    private final MarketDataSettingsRepository repo;
    private final Map<String, MarketDataClient> clientsBySource;
    private final Clock clock;
    private final ExecutionEngineClient executionEngine;
    private volatile MarketDataSettings cached;

    public MarketDataSettingsService(
            MarketDataSettingsRepository repo,
            List<MarketDataClient> clients,
            Clock clock,
            ExecutionEngineClient executionEngine) {
        this.repo = repo;
        this.clientsBySource =
                clients.stream().collect(Collectors.toMap(MarketDataClient::source, Function.identity()));
        this.clock = clock;
        this.executionEngine = executionEngine;
    }

    /** Asks ExecutionEngine (a few seconds at most) whether IBKR data is available now. */
    public IbkrStatus ibkrStatus() {
        try {
            ExecutionEngineClient.EngineStatus status =
                    executionEngine.engineStatus(ExecutionEngineClient.STATUS_TIMEOUTS);
            return status.connected()
                    ? new IbkrStatus(true, true, null)
                    : new IbkrStatus(true, false, "ExecutionEngine is not connected to the IB gateway");
        } catch (FeignException e) {
            return new IbkrStatus(false, false, ExecutionEngineClient.describe(e));
        } catch (RuntimeException e) {
            return new IbkrStatus(false, false, "ExecutionEngine unreachable: " + e.getMessage());
        }
    }

    public MarketDataSettings current() {
        MarketDataSettings settings = cached;
        return settings != null ? settings : load();
    }

    public synchronized MarketDataSettings update(MarketDataChannel backtestChannel, MarketDataChannel liveChannel) {
        if (backtestChannel == null || liveChannel == null) {
            throw new IllegalArgumentException("backtestChannel and liveChannel are required (ALPACA, IBKR or YAHOO)");
        }
        MarketDataSettings before = current();
        MarketDataSettings updated =
                new MarketDataSettings(backtestChannel, liveChannel, clock.instant(), Actor.current());
        save(updated);
        log.info(
                "Market data channels saved by {}: backtests {} -> {}, live trading {} -> {}",
                updated.updatedBy(),
                before.backtestChannel(),
                backtestChannel,
                before.liveChannel(),
                liveChannel);
        return updated;
    }

    /** The history client of the backtest channel. */
    public MarketDataClient backtestClient() {
        return client(current().backtestChannel());
    }

    public MarketDataClient client(MarketDataChannel channel) {
        MarketDataClient client = clientsBySource.get(channel.source);
        if (client == null) {
            throw new IllegalStateException("No market data client for channel " + channel);
        }
        return client;
    }

    private synchronized MarketDataSettings load() {
        if (cached == null) {
            cached = repo.findById(1L)
                    .map(MarketDataSettingsService::toSettings)
                    .orElseGet(() -> {
                        MarketDataSettings defaults = MarketDataSettings.defaults();
                        repo.save(toEntity(defaults));
                        return defaults;
                    });
        }
        return cached;
    }

    private void save(MarketDataSettings settings) {
        repo.save(toEntity(settings));
        cached = settings;
    }

    private static MarketDataSettings toSettings(MarketDataSettingsEntity entity) {
        return new MarketDataSettings(
                entity.getBacktestChannel(), entity.getLiveChannel(), entity.getUpdatedAt(), entity.getUpdatedBy());
    }

    private static MarketDataSettingsEntity toEntity(MarketDataSettings settings) {
        MarketDataSettingsEntity entity = new MarketDataSettingsEntity();
        entity.setId(1L);
        entity.setBacktestChannel(settings.backtestChannel());
        entity.setLiveChannel(settings.liveChannel());
        entity.setUpdatedAt(settings.updatedAt());
        entity.setUpdatedBy(settings.updatedBy());
        return entity;
    }
}
