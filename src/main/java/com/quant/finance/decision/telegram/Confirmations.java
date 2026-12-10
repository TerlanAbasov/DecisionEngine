package com.quant.finance.decision.telegram;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Actions waiting for their ✅ / ❌ button: each is valid for {@link #TTL} and can only be answered by the Telegram user who asked for it, once.
 */
@Component
@RequiredArgsConstructor
public class Confirmations {

    static final Duration TTL = Duration.ofMinutes(2);
    static final String CONFIRM = "cf:";
    static final String CANCEL = "cx:";

    private static final SecureRandom RANDOM = new SecureRandom();

    private final Clock clock;
    private final Map<String, Pending> pending = new ConcurrentHashMap<>();

    /** {@code action} runs on confirm and returns the HTML to show as the outcome. */
    record Pending(
            long telegramUserId, String username, String description, Supplier<String> action, Instant expiresAt) {}

    /** The outcome of pressing a button: {@code html} replaces the question, {@code toast} is the short popup. */
    record Answer(String html, String toast) {}

    String request(long telegramUserId, String username, String description, Supplier<String> action) {
        prune();
        byte[] bytes = new byte[8];
        RANDOM.nextBytes(bytes);
        String token = HexFormat.of().formatHex(bytes);
        pending.put(
                token,
                new Pending(
                        telegramUserId,
                        username,
                        description,
                        action,
                        clock.instant().plus(TTL)));
        return token;
    }

    /** {@code data} is the pressed button's callback data; null when it is not one of ours. */
    Answer answer(String data, long telegramUserId) {
        boolean confirm = data.startsWith(CONFIRM);
        if (!confirm && !data.startsWith(CANCEL)) {
            return null;
        }
        String token = data.substring(CONFIRM.length());
        Pending action = pending.get(token);
        if (action == null || clock.instant().isAfter(action.expiresAt())) {
            pending.remove(token);
            return new Answer("⌛ Expired — send the command again.", "Expired");
        }
        if (action.telegramUserId() != telegramUserId) {
            return new Answer(null, "Only the person who asked can answer this");
        }
        pending.remove(token);
        if (!confirm) {
            return new Answer("❌ Cancelled: " + Html.esc(action.description()), "Cancelled");
        }
        return new Answer(action.action().get(), "Done");
    }

    private void prune() {
        Instant now = clock.instant();
        pending.values().removeIf(p -> now.isAfter(p.expiresAt()));
    }

    int size() {
        return pending.size();
    }
}
