package com.quant.finance.decision.auth;

import com.quant.finance.decision.config.ApplicationProperties;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;

/** Issues the signed (HS256) bearer tokens a login returns: subject = username, "role" = the account's role. */
@Service
public class JwtService {

    public static final String ISSUER = "decision-engine";
    public static final String ROLE_CLAIM = "role";
    /** Role of the tokens this app signs for its own calls to ExecutionEngine. This app's API never accepts it. */
    public static final String SERVICE_ROLE = "SERVICE";
    /** Subject of those service tokens. */
    public static final String SERVICE_SUBJECT = "decision-engine";
    /** On a service token: the user whose action caused the call, shown in ExecutionEngine's logs. */
    public static final String ACTING_USER_CLAIM = "act";

    private static final Duration SERVICE_TOKEN_TTL = Duration.ofMinutes(2);

    private final JwtEncoder encoder;
    private final Clock clock;
    private final Duration ttl;

    public JwtService(JwtEncoder encoder, Clock clock, ApplicationProperties properties) {
        this.encoder = encoder;
        this.clock = clock;
        this.ttl = Duration.ofMinutes(properties.getSecurity().getTokenTtlMinutes());
    }

    public record IssuedToken(String value, Instant expiresAt) {}

    public IssuedToken issue(String username, Role role) {
        Instant now = clock.instant().truncatedTo(ChronoUnit.SECONDS); // JWT times are whole seconds
        Instant expiresAt = now.plus(ttl);
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(ISSUER)
                .subject(username)
                .issuedAt(now)
                .expiresAt(expiresAt)
                .claim(ROLE_CLAIM, role.name())
                .build();
        JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();
        String token = encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
        return new IssuedToken(token, expiresAt);
    }

    /**
     * A short-lived token for one call to ExecutionEngine (same secret): subject decision-engine, role SERVICE and,
     * when a user triggered the call, "act" = their username. ExecutionEngine lets it send BUY/SELL commands only.
     */
    public String issueServiceToken(String actingUser) {
        Instant now = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        JwtClaimsSet.Builder claims = JwtClaimsSet.builder()
                .issuer(ISSUER)
                .subject(SERVICE_SUBJECT)
                .issuedAt(now)
                .expiresAt(now.plus(SERVICE_TOKEN_TTL))
                .claim(ROLE_CLAIM, SERVICE_ROLE);
        if (actingUser != null && !actingUser.isBlank()) {
            claims.claim(ACTING_USER_CLAIM, actingUser);
        }
        JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();
        return encoder.encode(JwtEncoderParameters.from(header, claims.build())).getTokenValue();
    }
}
