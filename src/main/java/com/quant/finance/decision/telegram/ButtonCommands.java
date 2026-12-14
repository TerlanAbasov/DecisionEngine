package com.quant.finance.decision.telegram;

import com.quant.finance.decision.telegram.TelegramApi.Button;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.stereotype.Component;

/**
 * Buttons that run a command, also when the command is longer than Telegram's 64 bytes of callback data (a long
 * strategy name): such a command is kept here under a short token ({@value #PREFIX}TOKEN) and looked up when the
 * button is pressed. Only the latest {@value #KEEP} are kept, and none survive a restart: an old button then says
 * it expired.
 */
@Component
public class ButtonCommands {

    static final String PREFIX = "rc:";
    static final int KEEP = 2000;
    private static final int CALLBACK_LIMIT = 64;

    private final AtomicLong next = new AtomicLong();
    private final Map<String, String> commands = new LinkedHashMap<>(16, 0.75f, false) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
            return size() > KEEP;
        }
    };

    /** A button that runs {@code /command} for whoever presses it, like a typed command. */
    public Button button(String text, String command) {
        Button direct = BotReply.command(text, command);
        if (direct.data().getBytes(StandardCharsets.UTF_8).length <= CALLBACK_LIMIT) {
            return direct;
        }
        String token = Long.toString(next.incrementAndGet(), 36);
        synchronized (commands) {
            commands.put(token, command);
        }
        return new Button(text, PREFIX + token);
    }

    static boolean isToken(String data) {
        return data != null && data.startsWith(PREFIX);
    }

    /** The command behind a token button; empty when it expired. */
    Optional<String> command(String data) {
        synchronized (commands) {
            return Optional.ofNullable(commands.get(data.substring(PREFIX.length())));
        }
    }
}
