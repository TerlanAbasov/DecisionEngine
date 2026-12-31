package com.quant.finance.decision.param;

import java.time.LocalDateTime;

/** A row of app_param: one parameter override. */
public record ParamRow(String scope, String key, String value, String updatedBy, LocalDateTime updatedAt) {}
