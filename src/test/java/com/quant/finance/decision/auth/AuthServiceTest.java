package com.quant.finance.decision.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

class AuthServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-07T10:00:00Z");

    private final AppUserRepository users = mock(AppUserRepository.class);
    private final JwtService jwtService = mock(JwtService.class);
    private final PasswordEncoder encoder = new BCryptPasswordEncoder(4); // low cost: fast tests
    private AuthService service;

    @BeforeEach
    void setUp() {
        service = new AuthService(users, encoder, jwtService, Clock.fixed(NOW, ZoneOffset.UTC), event -> {});
        when(jwtService.issue(any(), any())).thenReturn(new JwtService.IssuedToken("jwt", NOW.plusSeconds(60)));
    }

    private AppUserEntity user(String name, String password, Role role, boolean enabled) {
        AppUserEntity user = new AppUserEntity();
        user.setUsername(name);
        user.setPasswordHash(encoder.encode(password));
        user.setRole(role);
        user.setEnabled(enabled);
        user.setCreatedAt(NOW);
        when(users.findByUsername(name)).thenReturn(Optional.of(user));
        return user;
    }

    @Test
    void loginWithRightPasswordIssuesTokenAndStampsLastLogin() {
        AppUserEntity alice = user("alice", "secret123", Role.ADMIN, true);

        var response = service.login(" alice ", "secret123");

        assertThat(response.token()).isEqualTo("jwt");
        assertThat(response.username()).isEqualTo("alice");
        assertThat(response.role()).isEqualTo(Role.ADMIN);
        assertThat(alice.getLastLoginAt()).isEqualTo(NOW);
    }

    @Test
    void wrongPasswordUnknownUserAndDisabledUserAllFailTheSameWay() {
        user("alice", "secret123", Role.USER, true);
        user("bob", "secret123", Role.USER, false);
        when(users.findByUsername("nobody")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.login("alice", "wrong-pass")).isInstanceOf(BadCredentialsException.class);
        assertThatThrownBy(() -> service.login("nobody", "secret123")).isInstanceOf(BadCredentialsException.class);
        assertThatThrownBy(() -> service.login("bob", "secret123")).isInstanceOf(BadCredentialsException.class);
        assertThatThrownBy(() -> service.login(null, null)).isInstanceOf(BadCredentialsException.class);
        verify(jwtService, never()).issue(any(), any());
    }

    @Test
    void createStoresHashNotPasswordAndDefaultsToUser() {
        when(users.existsByUsername("carol")).thenReturn(false);

        var created = service.create("carol", "longenough", null);

        assertThat(created.role()).isEqualTo(Role.USER);
        assertThat(created.enabled()).isTrue();
        verify(users)
                .save(org.mockito.ArgumentMatchers.argThat(
                        saved -> !saved.getPasswordHash().equals("longenough")
                                && encoder.matches("longenough", saved.getPasswordHash())));
    }

    @Test
    void createRefusesShortPasswordBadNameAndDuplicates() {
        when(users.existsByUsername("dave")).thenReturn(true);

        assertThatThrownBy(() -> service.create("erin", "short", Role.USER))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("at least 8");
        assertThatThrownBy(() -> service.create("a b", "longenough", Role.USER))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.create("dave", "longenough", Role.USER))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("already exists");
    }

    @Test
    void changePasswordNeedsTheCurrentOne() {
        AppUserEntity alice = user("alice", "secret123", Role.USER, true);

        assertThatThrownBy(() -> service.changePassword("alice", "wrong-pass", "newsecret1"))
                .isInstanceOf(IllegalArgumentException.class);

        service.changePassword("alice", "secret123", "newsecret1");
        assertThat(encoder.matches("newsecret1", alice.getPasswordHash())).isTrue();
    }

    @Test
    void adminCannotDisableThemselvesButCanDisableOthers() {
        user("alice", "secret123", Role.ADMIN, true);
        AppUserEntity bob = user("bob", "secret123", Role.USER, true);

        assertThatThrownBy(() -> service.setEnabled("alice", "alice", false))
                .isInstanceOf(IllegalArgumentException.class);

        service.setEnabled("alice", "bob", false);
        assertThat(bob.isEnabled()).isFalse();
    }
}
