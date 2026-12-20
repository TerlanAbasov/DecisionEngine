package com.quant.finance.decision.domain;

public enum JobKind {
    RUN,
    RUN_ALL,
    PAIRS,
    LEVERAGED,
    ENSEMBLE,
    /** The strategy plan: each strategy on its own tickers, all in parallel. */
    PLAN
}
