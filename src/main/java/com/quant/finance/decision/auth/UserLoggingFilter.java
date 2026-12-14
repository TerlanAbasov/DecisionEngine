package com.quant.finance.decision.auth;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Puts the caller's username into the MDC as "user" (every log line of the request shows who made it) and writes one
 * audit line per changing request: user, method, URI, status and duration. Runs in the security chain right after the
 * bearer-token filter, so the user is known. Not a @Component: SecurityConfig adds it to the chain itself.
 */
@Slf4j
public class UserLoggingFilter extends OncePerRequestFilter {

    public static final String MDC_KEY = "user";
    public static final String ANONYMOUS_USER = "anonymous";
    static final String ANONYMOUS = ANONYMOUS_USER;
    private static final Set<String> CHANGING_METHODS = Set.of("POST", "PUT", "PATCH", "DELETE");

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String user = currentUser();
        MDC.put(MDC_KEY, user);
        long started = System.nanoTime();
        try {
            chain.doFilter(request, response);
        } finally {
            if (CHANGING_METHODS.contains(request.getMethod())) {
                long millis = (System.nanoTime() - started) / 1_000_000;
                log.info(
                        "AUDIT user={} {} {} -> {} from {} ({} ms)",
                        user,
                        request.getMethod(),
                        uri(request),
                        response.getStatus(),
                        request.getRemoteAddr(),
                        millis);
            }
            MDC.remove(MDC_KEY);
        }
    }

    private static String currentUser() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || auth instanceof AnonymousAuthenticationToken) {
            return ANONYMOUS;
        }
        return auth.getName();
    }

    private static String uri(HttpServletRequest request) {
        String query = request.getQueryString();
        return query == null ? request.getRequestURI() : request.getRequestURI() + "?" + query;
    }
}
