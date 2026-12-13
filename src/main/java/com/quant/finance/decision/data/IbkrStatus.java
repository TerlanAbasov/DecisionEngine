package com.quant.finance.decision.data;

/**
 * Whether the IBKR channel can serve data right now: ExecutionEngine reachable and connected to the IB gateway.
 * {@code message} says what is wrong when it can't.
 */
public record IbkrStatus(boolean executionEngineReachable, boolean gatewayConnected, String message) {}
