package com.quant.finance.decision.telegram;

import com.quant.finance.decision.config.ApplicationProperties;
import com.quant.finance.decision.telegram.TelegramApi.Button;
import jakarta.annotation.PreDestroy;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.telegram.telegrambots.meta.exceptions.TelegramApiRequestException;

/**
 * Sends Telegram messages from one background thread, so a slow or unreachable Telegram never holds up the caller (a trading tick, a request).
 * At most {@value #QUEUE_SIZE} messages wait; beyond that new ones are dropped and logged. A message Telegram refuses as bad HTML is resent as plain text.
 */
@Slf4j
@Service
public class TelegramSender {

    static final int QUEUE_SIZE = 500;
    static final int MAX_LENGTH = 4000; // Telegram's limit is 4096 characters
    private static final long MAX_RETRY_WAIT_SECONDS = 30;

    private final TelegramApi api;
    private final ApplicationProperties properties;
    private final Clock clock;
    private final ThreadPoolExecutor executor;
    private final Map<String, Instant> lastSent = new ConcurrentHashMap<>();

    public TelegramSender(TelegramApi api, ApplicationProperties properties, Clock clock) {
        this.api = api;
        this.properties = properties;
        this.clock = clock;
        this.executor = new ThreadPoolExecutor(
                1, 1, 0, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(QUEUE_SIZE), runnable -> {
                    Thread thread = new Thread(runnable, "telegram-send");
                    thread.setDaemon(true);
                    return thread;
                });
        this.executor.setRejectedExecutionHandler(
                (task, pool) -> log.warn("Telegram: {} messages already waiting, one dropped", QUEUE_SIZE));
    }

    public boolean enabled() {
        return properties.getTelegram().isEnabled();
    }

    /** The bot is on and notifications are not switched off; replies to commands only need {@link #enabled()}. */
    private boolean notifying() {
        return enabled() && properties.getTelegram().isNotificationsEnabled();
    }

    /**
     * To the notification chat (app_param telegram.chatId); nothing when the bot is off, notifications are switched
     * off (telegram.notificationsEnabled) or no chat is set.
     */
    public void notify(String html) {
        String chatId = properties.getTelegram().getNotifyChatId();
        if (!notifying() || chatId == null || chatId.isBlank()) {
            return;
        }
        send(chatId, html, List.of());
    }

    /** To the notification chat, with buttons. */
    public void notify(String html, List<List<Button>> rows) {
        String chatId = properties.getTelegram().getNotifyChatId();
        if (!notifying() || chatId == null || chatId.isBlank()) {
            return;
        }
        send(chatId, html, rows);
    }

    /** Sends a PNG with a caption (Telegram allows 1024 characters) and buttons. */
    public void sendPhoto(String chatId, byte[] png, String captionHtml, List<List<Button>> rows) {
        if (!enabled()) {
            return;
        }
        String caption =
                captionHtml.length() > 1000 ? Html.esc(Html.plain(captionHtml)).substring(0, 1000) : captionHtml;
        executor.execute(() -> {
            try {
                api.sendPhoto(chatId, png, caption, rows);
            } catch (Exception e) {
                log.warn("Telegram: could not send a picture to {}: {}", chatId, e.getMessage());
            }
        });
    }

    /** Takes a message's buttons away. */
    public void clearButtons(String chatId, int messageId) {
        if (!enabled()) {
            return;
        }
        executor.execute(() -> {
            try {
                api.clearButtons(chatId, messageId);
            } catch (Exception e) {
                log.debug("Telegram: could not clear the buttons of {} in {}: {}", messageId, chatId, e.getMessage());
            }
        });
    }

    /** {@link #notify} at most once per {@code window} for {@code key}: for alerts that could otherwise repeat every tick. */
    public void notifyThrottled(String key, Duration window, String html) {
        if (allow(key, window)) {
            notify(html);
        }
    }

    /** Sends {@code html} with {@code rows} of buttons (empty: none). */
    public void send(String chatId, String html, List<List<Button>> rows) {
        if (!enabled()) {
            return;
        }
        String text = truncated(html);
        executor.execute(() -> deliver(chatId, text, rows));
    }

    /** Replaces a message's text; its buttons go away. */
    public void edit(String chatId, int messageId, String html) {
        edit(chatId, messageId, html, List.of());
    }

    /** Replaces a message's text and buttons. */
    public void edit(String chatId, int messageId, String html, List<List<Button>> rows) {
        if (!enabled()) {
            return;
        }
        String text = truncated(html);
        executor.execute(() -> {
            try {
                api.editMessage(chatId, messageId, text, rows);
            } catch (Exception e) {
                log.warn("Telegram: could not edit message {} in {}: {}", messageId, chatId, e.getMessage());
            }
        });
    }

    /** Answers a button press right away (Telegram shows a spinner until then); a failure is only logged. */
    public void answerCallback(String callbackId, String text) {
        try {
            api.answerCallback(callbackId, text);
        } catch (Exception e) {
            log.debug("Telegram: could not answer callback {}: {}", callbackId, e.getMessage());
        }
    }

    /** True at most once per {@code window} for {@code key}. */
    boolean allow(String key, Duration window) {
        Instant now = clock.instant();
        boolean[] allowed = {false};
        lastSent.compute(key, (k, last) -> {
            if (last == null || !now.isBefore(last.plus(window))) {
                allowed[0] = true;
                return now;
            }
            return last;
        });
        return allowed[0];
    }

    private void deliver(String chatId, String html, List<List<Button>> rows) {
        try {
            sendWithRetry(chatId, html, rows);
        } catch (TelegramApiRequestException e) {
            if (Integer.valueOf(400).equals(e.getErrorCode())
                    && String.valueOf(e.getApiResponse()).contains("parse")) {
                try {
                    api.sendMessage(chatId, Html.esc(Html.plain(html)), rows);
                    return;
                } catch (Exception again) {
                    log.warn("Telegram: message to {} refused even as plain text: {}", chatId, again.getMessage());
                    return;
                }
            }
            log.warn("Telegram: message to {} refused: {} {}", chatId, e.getErrorCode(), e.getApiResponse());
        } catch (Exception e) {
            log.warn("Telegram: could not send to {}: {}", chatId, e.getMessage());
        }
    }

    private void sendWithRetry(String chatId, String html, List<List<Button>> rows) throws Exception {
        try {
            api.sendMessage(chatId, html, rows);
        } catch (TelegramApiRequestException e) {
            Integer retryAfter =
                    e.getParameters() == null ? null : e.getParameters().getRetryAfter();
            if (!Integer.valueOf(429).equals(e.getErrorCode()) || retryAfter == null) {
                throw e;
            }
            Thread.sleep(Duration.ofSeconds(Math.min(retryAfter, MAX_RETRY_WAIT_SECONDS)));
            api.sendMessage(chatId, html, rows);
        }
    }

    static String truncated(String html) {
        if (html == null) {
            return "";
        }
        return html.length() <= MAX_LENGTH ? html : html.substring(0, MAX_LENGTH) + "\n…";
    }

    @PreDestroy
    void shutdown() throws InterruptedException {
        executor.shutdown();
        executor.awaitTermination(5, TimeUnit.SECONDS); // let the shutdown notice go out
    }
}
