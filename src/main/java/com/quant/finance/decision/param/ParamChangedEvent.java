package com.quant.finance.decision.param;

import com.quant.finance.decision.config.DecisionParam;

/** {@code param} now has {@code value} in ApplicationProperties (a row was added, changed or removed). */
public record ParamChangedEvent(DecisionParam param, String value) {}
