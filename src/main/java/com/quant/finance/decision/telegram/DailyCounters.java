package com.quant.finance.decision.telegram;

import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.stereotype.Component;

/** What happened since the last daily summary that is not in the database: backtest jobs, watched-signal flips, failed logins. */
@Component
public class DailyCounters {

    final AtomicInteger jobsCompleted = new AtomicInteger();
    final AtomicInteger jobsFailed = new AtomicInteger();
    final AtomicInteger watchedFlips = new AtomicInteger();
    final AtomicInteger failedLogins = new AtomicInteger();
    final AtomicInteger alpacaErrors = new AtomicInteger();

    void reset() {
        jobsCompleted.set(0);
        jobsFailed.set(0);
        watchedFlips.set(0);
        failedLogins.set(0);
        alpacaErrors.set(0);
    }
}
