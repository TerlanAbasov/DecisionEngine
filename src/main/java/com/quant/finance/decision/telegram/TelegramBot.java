package com.quant.finance.decision.telegram;

import com.quant.finance.decision.config.ApplicationProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.longpolling.TelegramBotsLongPollingApplication;
import org.telegram.telegrambots.longpolling.util.LongPollingSingleThreadUpdateConsumer;

/**
 * Receives commands by long polling (the app asks Telegram for new messages; no webhook, no open port) while application.telegram.enabled.
 * Only one app may poll a bot token, which is why DecisionEngine has its own bot. A failure to start (bad token, no network) is logged, not fatal.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TelegramBot implements SmartLifecycle {

    private final ApplicationProperties properties;
    private final CommandRouter router;
    private final TelegramApi api;
    private TelegramBotsLongPollingApplication polling;
    private volatile boolean running;

    @Override
    public void start() {
        running = true;
        if (!properties.getTelegram().isEnabled()) {
            return;
        }
        try {
            polling = new TelegramBotsLongPollingApplication();
            polling.registerBot(
                    properties.getTelegram().getBotToken(), (LongPollingSingleThreadUpdateConsumer) router::onUpdate);
            api.setCommands(router.menu());
            log.info(
                    "Telegram bot started (long polling), {} commands",
                    router.menu().size());
        } catch (Exception e) {
            log.error("Telegram bot could not start: {}", e.getMessage(), e);
        }
    }

    @Override
    public void stop() {
        running = false;
        if (polling != null) {
            try {
                polling.close();
            } catch (Exception e) {
                log.warn("Telegram bot did not stop cleanly: {}", e.getMessage());
            }
            polling = null;
        }
    }

    @Override
    public boolean isRunning() {
        return running;
    }
}
