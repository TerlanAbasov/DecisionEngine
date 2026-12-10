package com.quant.finance.decision.auth;

import com.quant.finance.decision.auth.AuthDtos.LoginResponse;
import com.quant.finance.decision.auth.AuthDtos.MeDto;
import com.quant.finance.decision.auth.AuthDtos.UserDto;
import com.quant.finance.decision.event.Actor;
import com.quant.finance.decision.event.Events.SecurityEvent;
import com.quant.finance.decision.event.Events.SecurityKind;
import java.time.Clock;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Login, password changes and account management. Passwords are checked and stored as BCrypt hashes only. */
@Slf4j
@Service
public class AuthService {

    static final int MIN_PASSWORD_LENGTH = 8;
    private static final Pattern USERNAME = Pattern.compile("[A-Za-z0-9._-]{3,64}");

    private final AppUserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final Clock clock;
    private final ApplicationEventPublisher events;
    /** Compared against when the username is unknown, so a miss costs as long as a wrong password. */
    private final String dummyHash;

    public AuthService(
            AppUserRepository users,
            PasswordEncoder passwordEncoder,
            JwtService jwtService,
            Clock clock,
            ApplicationEventPublisher events) {
        this.users = users;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.clock = clock;
        this.events = events;
        this.dummyHash = passwordEncoder.encode("not-a-real-password");
    }

    @Transactional
    public LoginResponse login(String username, String password) {
        String name = username == null ? "" : username.trim();
        AppUserEntity user = users.findByUsername(name).orElse(null);
        String raw = password == null ? "" : password;
        boolean matches = passwordEncoder.matches(raw, user == null ? dummyHash : user.getPasswordHash());
        if (user == null || !matches || !user.isEnabled()) {
            log.warn("Failed login for username '{}'", name);
            security(
                    SecurityKind.LOGIN_FAILED,
                    name,
                    user == null ? "unknown user" : !user.isEnabled() ? "disabled" : "wrong password");
            throw new BadCredentialsException("Invalid username or password");
        }
        user.setLastLoginAt(clock.instant());
        JwtService.IssuedToken token = jwtService.issue(user.getUsername(), user.getRole());
        log.info("User '{}' logged in", user.getUsername());
        return new LoginResponse(token.value(), user.getUsername(), user.getRole(), token.expiresAt());
    }

    @Transactional
    public void changePassword(String username, String currentPassword, String newPassword) {
        AppUserEntity user = find(username);
        if (currentPassword == null || !passwordEncoder.matches(currentPassword, user.getPasswordHash())) {
            throw new IllegalArgumentException("Current password is wrong");
        }
        user.setPasswordHash(encodeChecked(newPassword));
        log.info("User '{}' changed their password", username);
        security(SecurityKind.PASSWORD_CHANGED, username, null);
    }

    @Transactional(readOnly = true)
    public MeDto me(String username) {
        AppUserEntity user = find(username);
        return new MeDto(user.getUsername(), user.getRole(), user.getTelegramUserId() != null);
    }

    @Transactional(readOnly = true)
    public List<UserDto> list() {
        return users.findAllByOrderByUsernameAsc().stream().map(UserDto::of).toList();
    }

    @Transactional
    public UserDto create(String username, String password, Role role) {
        String name = username == null ? "" : username.trim();
        if (!USERNAME.matcher(name).matches()) {
            throw new IllegalArgumentException("Username must be 3-64 characters: letters, digits, '.', '_' or '-'");
        }
        if (users.existsByUsername(name)) {
            throw new IllegalArgumentException("User '" + name + "' already exists");
        }
        AppUserEntity user = new AppUserEntity();
        user.setUsername(name);
        user.setPasswordHash(encodeChecked(password));
        user.setRole(role == null ? Role.USER : role);
        user.setEnabled(true);
        user.setCreatedAt(clock.instant());
        users.save(user);
        log.info("Created user '{}' with role {}", name, user.getRole());
        security(SecurityKind.USER_CREATED, name, "role " + user.getRole());
        return UserDto.of(user);
    }

    @Transactional
    public UserDto setEnabled(String actingUser, String username, boolean enabled) {
        if (!enabled && username.equals(actingUser)) {
            throw new IllegalArgumentException("You cannot disable your own account");
        }
        AppUserEntity user = find(username);
        user.setEnabled(enabled);
        log.info("User '{}' {}", username, enabled ? "enabled" : "disabled");
        security(enabled ? SecurityKind.USER_ENABLED : SecurityKind.USER_DISABLED, username, null);
        return UserDto.of(user);
    }

    @Transactional
    public void resetPassword(String username, String newPassword) {
        AppUserEntity user = find(username);
        user.setPasswordHash(encodeChecked(newPassword));
        log.info("Password of user '{}' reset", username);
        security(SecurityKind.PASSWORD_RESET, username, null);
    }

    private void security(SecurityKind kind, String username, String detail) {
        events.publishEvent(new SecurityEvent(kind, username, Actor.current(), detail));
    }

    private AppUserEntity find(String username) {
        return users.findByUsername(username)
                .orElseThrow(() -> new NoSuchElementException("No user '" + username + "'"));
    }

    private String encodeChecked(String password) {
        if (password == null || password.length() < MIN_PASSWORD_LENGTH) {
            throw new IllegalArgumentException("Password must be at least " + MIN_PASSWORD_LENGTH + " characters");
        }
        return passwordEncoder.encode(password);
    }
}
