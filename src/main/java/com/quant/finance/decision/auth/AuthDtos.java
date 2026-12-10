package com.quant.finance.decision.auth;

import java.time.Instant;

/** Request and response bodies of /api/auth and /api/users. */
public final class AuthDtos {

    private AuthDtos() {}

    public record LoginRequest(String username, String password) {}

    public record LoginResponse(String token, String username, Role role, Instant expiresAt) {}

    public record MeDto(String username, Role role, boolean telegramLinked) {}

    public record ChangePasswordRequest(String currentPassword, String newPassword) {}

    public record CreateUserRequest(String username, String password, Role role) {}

    public record ResetPasswordRequest(String password) {}

    public record UserDto(
            String username,
            Role role,
            boolean enabled,
            Instant createdAt,
            Instant lastLoginAt,
            boolean telegramLinked) {
        static UserDto of(AppUserEntity user) {
            return new UserDto(
                    user.getUsername(),
                    user.getRole(),
                    user.isEnabled(),
                    user.getCreatedAt(),
                    user.getLastLoginAt(),
                    user.getTelegramUserId() != null);
        }
    }

    /** A one-time code to send the bot as /link CODE; {@code botUsername} is the bot to send it to (may be blank). */
    public record TelegramLinkCodeDto(String code, Instant expiresAt, String botUsername) {}
}
