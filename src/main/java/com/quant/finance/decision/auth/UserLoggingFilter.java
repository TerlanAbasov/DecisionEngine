package com.quant.finance.decision.auth;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Puts the caller's username into the MDC as "user" (every log line of the request shows who made it) and writes one
 * audit line per request: user, method, URI, status and duration. GETs that EngineUI polls every few seconds while a
 * page is open ({@link #POLLED}) are left out, so the log isn't flooded. Runs in the security chain right after the
 * bearer-token filter, so the user is known. Not a @Component: SecurityConfig adds it to the chain itself.
 */
@Slf4j
public class UserLoggingFilter extends OncePerRequestFilter {

    public static final String MDC_KEY = "user";
    public static final String ANONYMOUS_USER = "anonymous";
    static final String ANONYMOUS = ANONYMOUS_USER;
    /** Read-only paths EngineUI polls every 5 to 30 s; a GET of one of these (or below it) gets no audit line. */
    static final List<String> POLLED = List.of(
            "/api/autotrade/status",
            "/api/autotrade/plan",
            "/api/autotrade/commands",
            "/api/autotrade/runs",
            "/api/autotrade/live-feed",
            "/api/autotrade/pauses",
            "/api/market-data/settings",
            "/api/backtests/jobs/",
            "/actuator/");

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String user = currentUser();
        MDC.put(MDC_KEY, user);
        long started = System.nanoTime();
        try {
            chain.doFilter(request, response);
        } finally {
            if (audited(request.getMethod(), request.getRequestURI())) {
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

    /** Every request but an OPTIONS preflight or a GET of a {@link #POLLED} path. */
    static boolean audited(String method, String path) {
        if ("OPTIONS".equals(method)) {
            return false;
        }
        if (!"GET".equals(method) && !"HEAD".equals(method)) {
            return true;
        }
        return POLLED.stream()
                .noneMatch(
                        polled -> path.equals(polled) || path.startsWith(polled.endsWith("/") ? polled : polled + "/"));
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
