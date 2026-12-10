package com.quant.finance.decision.event;

import com.quant.finance.decision.auth.UserLoggingFilter;
import org.slf4j.MDC;

/** Who is doing what the current thread does: the MDC user (set for API requests and bot commands), else "system" (scheduled work). */
public final class Actor {

    public static final String SYSTEM = "system";

    private Actor() {}

    public static String current() {
        String user = MDC.get(UserLoggingFilter.MDC_KEY);
        return user == null || user.isBlank() ? SYSTEM : user;
    }
}
