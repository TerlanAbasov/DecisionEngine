package com.quant.finance.decision.telegram;

import com.quant.finance.decision.config.ApplicationProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Slf4j
@Configuration
public class TelegramConfig {

    /** The real client while application.telegram.enabled (a token is then required), otherwise one that sends nothing. */
    @Bean
    public TelegramApi telegramApi(ApplicationProperties properties) {
        ApplicationProperties.Telegram telegram = properties.getTelegram();
        if (!telegram.isEnabled()) {
            log.info("Telegram bot is off (application.telegram.enabled=false)");
            return TelegramApi.DISABLED;
        }
        if (telegram.getBotToken() == null || telegram.getBotToken().isBlank()) {
            throw new IllegalStateException(
                    "application.telegram.enabled is true but bot-token is empty (set DECISION_ENGINE_TELEGRAM_TOKEN)");
        }
        return new TelegramClientApi(telegram.getBotToken());
    }
}
