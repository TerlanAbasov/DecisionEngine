package com.quant.finance.decision.param;

import java.time.LocalDateTime;

/**
 * A parameter: value is what DecisionEngine uses now; defaultValue what it uses without a row in app_param (its
 * value at startup, from application-*.yml or built in); overridden: a row sets it. min/max bound a number or duration.
 */
public record ParamDto(
        String scope,
        String key,
        String value,
        String defaultValue,
        boolean overridden,
        String kind,
        String min,
        String max,
        String description,
        String updatedBy,
        LocalDateTime updatedAt) {}
