package com.quant.finance.decision.telegram;

import com.quant.finance.decision.auth.AppUserEntity;
import com.quant.finance.decision.auth.AppUserRepository;
import com.quant.finance.decision.event.Actor;
import com.quant.finance.decision.event.Events.SecurityEvent;
import com.quant.finance.decision.event.Events.SecurityKind;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Links an app account to a Telegram user: EngineUI asks for a one-time code, the user sends {@code /link CODE} to the bot. The bot obeys only linked,
 * enabled accounts. Codes live in memory for {@link #CODE_TTL}; a restart simply means asking for a new one.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TelegramLinkService {

    static final Duration CODE_TTL = Duration.ofMinutes(10);
    private static final String ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"; // no 0/O, 1/I
    private static final int CODE_LENGTH = 8;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final AppUserRepository users;
    private final Clock clock;
    private final ApplicationEventPublisher events;
    private final Map<String, PendingCode> codes = new ConcurrentHashMap<>();

    public record LinkCode(String code, Instant expiresAt) {}

    private record PendingCode(String username, Instant expiresAt) {}

    /** A fresh code for {@code username}; any earlier code of theirs stops working. */
    public LinkCode newCode(String username) {
        Instant now = clock.instant();
        codes.values().removeIf(c -> c.username().equals(username) || now.isAfter(c.expiresAt()));
        StringBuilder code = new StringBuilder(CODE_LENGTH);
        for (int i = 0; i < CODE_LENGTH; i++) {
            code.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
        }
        Instant expiresAt = now.plus(CODE_TTL);
        codes.put(code.toString(), new PendingCode(username, expiresAt));
        return new LinkCode(code.toString(), expiresAt);
    }

    /** Links the code's account to {@code telegramUserId} and returns its username; IllegalArgumentException when that cannot be done. */
    @Transactional
    public String link(String code, long telegramUserId) {
        String key = code == null ? "" : code.trim().toUpperCase(Locale.ROOT);
        PendingCode pending = codes.remove(key);
        if (pending == null || clock.instant().isAfter(pending.expiresAt())) {
            throw new IllegalArgumentException("That code is unknown or expired. Get a new one in EngineUI → Account.");
        }
        Optional<AppUserEntity> other = users.findByTelegramUserId(telegramUserId);
        if (other.isPresent() && !other.get().getUsername().equals(pending.username())) {
            throw new IllegalArgumentException("This Telegram account is already linked to another user.");
        }
        AppUserEntity user = users.findByUsername(pending.username())
                .orElseThrow(() -> new IllegalArgumentException("The account no longer exists."));
        if (!user.isEnabled()) {
            throw new IllegalArgumentException("The account is disabled.");
        }
        user.setTelegramUserId(telegramUserId);
        log.info("User '{}' linked Telegram user {}", user.getUsername(), telegramUserId);
        events.publishEvent(
                new SecurityEvent(SecurityKind.TELEGRAM_LINKED, user.getUsername(), user.getUsername(), null));
        return user.getUsername();
    }

    @Transactional
    public void unlink(String username) {
        AppUserEntity user = users.findByUsername(username)
                .orElseThrow(() -> new NoSuchElementException("No user '" + username + "'"));
        if (user.getTelegramUserId() != null) {
            log.info("User '{}' unlinked from Telegram user {}", username, user.getTelegramUserId());
            user.setTelegramUserId(null);
            events.publishEvent(new SecurityEvent(SecurityKind.TELEGRAM_UNLINKED, username, Actor.current(), null));
        }
    }

    /** The enabled account linked to this Telegram user, if any. */
    @Transactional(readOnly = true)
    public Optional<AppUserEntity> userFor(long telegramUserId) {
        return users.findByTelegramUserId(telegramUserId).filter(AppUserEntity::isEnabled);
    }
}
