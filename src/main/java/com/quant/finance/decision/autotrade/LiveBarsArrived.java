package com.quant.finance.decision.autotrade;

import com.quant.finance.decision.autotrade.LiveDataSource.Base;
import java.time.Instant;

/** A closed bar of a symbol arrived from the live stream: checks that were waiting for it can run now. */
public record LiveBarsArrived(String symbol, Base base, Instant barOpen) {}
