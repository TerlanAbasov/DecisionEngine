package com.quant.finance.decision.config;

import com.quant.finance.decision.repository.PriceBarRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.CommandLineRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * On boot, drops cached bars whose interval differs from {@code application.alpaca.timeframe} (legacy rows without one included),
 * so changing e.g. 1Day to 1Min takes effect instead of serving the old bars. Idempotent.
 */
@Component
@Order(0)
@Slf4j
public class MarketDataTimeframeGuard implements CommandLineRunner {

    private final PriceBarRepository repo;
    private final ApplicationProperties properties;

    public MarketDataTimeframeGuard(PriceBarRepository repo, ApplicationProperties properties) {
        this.repo = repo;
        this.properties = properties;
    }

    @Override
    @Transactional
    public void run(String... args) {
        String frame = properties.getAlpaca().getTimeframe(); // every channel fetches at this interval
        int dropped = repo.deleteByTimeframeNot(frame);
        if (dropped > 0) {
            log.warn(
                    "Cleared {} cached price bars fetched at a different interval; they will refetch at '{}'.",
                    dropped,
                    frame);
        }
    }
}
