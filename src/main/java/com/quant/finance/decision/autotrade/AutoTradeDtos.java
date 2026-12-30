package com.quant.finance.decision.autotrade;

import java.time.Instant;
import java.util.List;

/** Shapes the auto-trading API returns. */
public final class AutoTradeDtos {
    private AutoTradeDtos() {}

    public record PageDto<T>(List<T> items, long total, int page, int size) {}

    /** The live channel auto-trading reads ({@code ALPACA} or {@code IBKR}) and, for IBKR, the feed's state. */
    public record LiveFeedDto(String liveChannel, IbkrLiveFeed.FeedStatus feed) {}

    public record LiveEventDto(Long id, Instant at, String kind, String symbol, String detail) {
        public static LiveEventDto of(LiveEventEntity row) {
            return new LiveEventDto(row.getId(), row.getAt(), row.getKind(), row.getSymbol(), row.getDetail());
        }
    }

    /** Body of POST /pauses. */
    public record PauseRequest(AutoTradePauses.Kind kind, String name) {}

    /** {@code configured}: ExecutionEngine's url is set; {@code running}: a pass is under way; {@code lastRun}: the last pass that had anything to look at. */
    public record StatusDto(
            AutoTradeSettings settings,
            boolean running,
            RunSummary lastRun,
            int checkEverySeconds,
            SessionGate.Status session) {}

    public record CommandDto(
            Long id,
            Instant createdAt,
            String strategy,
            String symbol,
            String timeframe,
            Instant barOpen,
            String side,
            double quantity,
            String orderType,
            Double limitPrice,
            String status,
            String response,
            Double delaySeconds) {

        /** {@code delaySeconds}: from the bar's close to the command (intraday frames only, see {@link SignalDelay}). */
        public static CommandDto of(AutoTradeCommandEntity command) {
            return new CommandDto(
                    command.getId(),
                    command.getCreatedAt(),
                    command.getStrategy(),
                    command.getSymbol(),
                    command.getTimeframe(),
                    command.getBarOpen(),
                    command.getSide(),
                    command.getQuantity(),
                    command.getOrderType(),
                    command.getLimitPrice(),
                    command.getStatus(),
                    command.getResponse(),
                    SignalDelay.seconds(command));
        }
    }
}
