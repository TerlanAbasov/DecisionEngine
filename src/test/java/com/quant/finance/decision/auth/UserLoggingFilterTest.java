package com.quant.finance.decision.auth;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

class UserLoggingFilterTest {

    private final UserLoggingFilter filter = new UserLoggingFilter();

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
        MDC.clear();
    }

    private String userSeenDuring(MockHttpServletRequest request) throws Exception {
        AtomicReference<String> seen = new AtomicReference<>();
        MockFilterChain chain = new MockFilterChain(new jakarta.servlet.http.HttpServlet() {
            @Override
            protected void service(
                    jakarta.servlet.http.HttpServletRequest req, jakarta.servlet.http.HttpServletResponse res) {
                seen.set(MDC.get(UserLoggingFilter.MDC_KEY));
            }
        });
        filter.doFilter(request, new MockHttpServletResponse(), chain);
        return seen.get();
    }

    @Test
    void authenticatedUserIsInMdcDuringTheRequestAndRemovedAfter() throws Exception {
        SecurityContextHolder.getContext()
                .setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                        "alice", null, List.of(new SimpleGrantedAuthority("ROLE_USER"))));

        String seen = userSeenDuring(new MockHttpServletRequest("PUT", "/api/strategies/X/enabled"));

        assertThat(seen).isEqualTo("alice");
        assertThat(MDC.get(UserLoggingFilter.MDC_KEY)).isNull();
    }

    @Test
    void unauthenticatedRequestIsLoggedAsAnonymous() throws Exception {
        String seen = userSeenDuring(new MockHttpServletRequest("POST", "/api/auth/login"));

        assertThat(seen).isEqualTo(UserLoggingFilter.ANONYMOUS);
        assertThat(MDC.get(UserLoggingFilter.MDC_KEY)).isNull();
    }

    @Test
    void everyRequestIsAuditedButPolledReadsAndPreflights() {
        org.assertj.core.api.Assertions.assertThat(UserLoggingFilter.audited("GET", "/api/params"))
                .isTrue();
        org.assertj.core.api.Assertions.assertThat(UserLoggingFilter.audited("GET", "/api/autotrade/settings"))
                .isTrue();
        org.assertj.core.api.Assertions.assertThat(UserLoggingFilter.audited("PUT", "/api/params/data.freshDays"))
                .isTrue();
        org.assertj.core.api.Assertions.assertThat(UserLoggingFilter.audited("POST", "/api/autotrade/status"))
                .isTrue();

        org.assertj.core.api.Assertions.assertThat(UserLoggingFilter.audited("GET", "/api/autotrade/status"))
                .isFalse();
        org.assertj.core.api.Assertions.assertThat(UserLoggingFilter.audited("GET", "/api/autotrade/commands"))
                .isFalse();
        org.assertj.core.api.Assertions.assertThat(UserLoggingFilter.audited("GET", "/api/backtests/jobs/abc-1"))
                .isFalse();
        org.assertj.core.api.Assertions.assertThat(UserLoggingFilter.audited("GET", "/api/autotrade/statuses"))
                .isTrue(); // only the polled path itself and what is below it
        org.assertj.core.api.Assertions.assertThat(UserLoggingFilter.audited("OPTIONS", "/api/params"))
                .isFalse();
    }
}
