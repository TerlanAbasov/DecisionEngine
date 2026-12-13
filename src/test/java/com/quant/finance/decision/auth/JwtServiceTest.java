package com.quant.finance.decision.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.quant.finance.decision.config.ApplicationProperties;
import com.quant.finance.decision.config.SecurityConfig;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import javax.crypto.SecretKey;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;

class JwtServiceTest {

    private static final String SECRET = "test-secret-test-secret-test-secret-42";

    private final SecurityConfig config = new SecurityConfig();

    private static ApplicationProperties properties(String secret) {
        ApplicationProperties properties = new ApplicationProperties();
        properties.getSecurity().setJwtSecret(secret);
        properties.getSecurity().setTokenTtlMinutes(60);
        return properties;
    }

    private JwtService service(String secret, Clock clock) {
        ApplicationProperties properties = properties(secret);
        return new JwtService(config.jwtEncoder(config.jwtSigningKey(properties)), clock, properties);
    }

    private JwtDecoder decoder(String secret) {
        return config.jwtDecoder(config.jwtSigningKey(properties(secret)));
    }

    @Test
    void issuedTokenDecodesWithSubjectRoleAndExpiry() {
        JwtService.IssuedToken token = service(SECRET, Clock.systemUTC()).issue("alice", Role.ADMIN);

        Jwt jwt = decoder(SECRET).decode(token.value());

        assertThat(jwt.getSubject()).isEqualTo("alice");
        assertThat(jwt.getClaimAsString(JwtService.ROLE_CLAIM)).isEqualTo("ADMIN");
        assertThat(jwt.getExpiresAt()).isEqualTo(token.expiresAt());
        assertThat(token.expiresAt()).isAfter(Instant.now().plusSeconds(59 * 60));
    }

    @Test
    void tokenSignedWithAnotherKeyIsRejected() {
        String token = service("another-secret-another-secret-another-1", Clock.systemUTC())
                .issue("alice", Role.USER)
                .value();

        assertThatThrownBy(() -> decoder(SECRET).decode(token)).isInstanceOf(JwtException.class);
    }

    @Test
    void expiredTokenIsRejected() {
        Clock twoHoursAgo = Clock.fixed(Instant.now().minusSeconds(2 * 3600), ZoneOffset.UTC);
        String token = service(SECRET, twoHoursAgo).issue("alice", Role.USER).value();

        assertThatThrownBy(() -> decoder(SECRET).decode(token)).isInstanceOf(JwtException.class);
    }

    @Test
    void shortSecretRefusesToStart() {
        assertThatThrownBy(() -> config.jwtSigningKey(properties("too-short")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("at least 32 bytes");
    }

    @Test
    void signingKeyIsHmacSha256() {
        SecretKey key = config.jwtSigningKey(properties(SECRET));
        assertThat(key.getAlgorithm()).isEqualTo("HmacSHA256");
    }

    @Test
    void serviceTokenNamesTheActingUserAndIsRefusedByThisApi() {
        String token = service(SECRET, Clock.systemUTC()).issueServiceToken("alice");

        // ExecutionEngine reads it with the same key; this app's own decoder refuses it
        JwtDecoder plain = org.springframework.security.oauth2.jwt.NimbusJwtDecoder.withSecretKey(
                        config.jwtSigningKey(properties(SECRET)))
                .build();
        Jwt jwt = plain.decode(token);
        assertThat(jwt.getSubject()).isEqualTo(JwtService.SERVICE_SUBJECT);
        assertThat(jwt.getClaimAsString(JwtService.ROLE_CLAIM)).isEqualTo(JwtService.SERVICE_ROLE);
        assertThat(jwt.getClaimAsString(JwtService.ACTING_USER_CLAIM)).isEqualTo("alice");
        assertThat(jwt.getExpiresAt()).isBefore(Instant.now().plusSeconds(3 * 60));

        assertThatThrownBy(() -> decoder(SECRET).decode(token)).isInstanceOf(JwtException.class);
    }

    @Test
    void serviceTokenWithoutUserHasNoActClaim() {
        String token = service(SECRET, Clock.systemUTC()).issueServiceToken(null);

        Jwt jwt = org.springframework.security.oauth2.jwt.NimbusJwtDecoder.withSecretKey(
                        config.jwtSigningKey(properties(SECRET)))
                .build()
                .decode(token);
        assertThat(jwt.hasClaim(JwtService.ACTING_USER_CLAIM)).isFalse();
    }
}
