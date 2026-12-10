package com.quant.finance.decision.telegram;

import java.util.List;
import java.util.Map;

/** The few Telegram Bot API calls DecisionEngine makes; a seam so the rest can be tested without Telegram. */
public interface TelegramApi {

    /** An inline button: {@code data} comes back in the callback when it is pressed. */
    record Button(String text, String data) {}

    void sendMessage(String chatId, String html, List<Button> buttons) throws Exception;

    void editMessage(String chatId, int messageId, String html) throws Exception;

    void answerCallback(String callbackId, String text) throws Exception;

    /** The command menu Telegram shows: name -> description. */
    void setCommands(Map<String, String> commands) throws Exception;

    /** Used while application.telegram.enabled is false: nothing leaves the app. */
    TelegramApi DISABLED = new TelegramApi() {
        @Override
        public void sendMessage(String chatId, String html, List<Button> buttons) {}

        @Override
        public void editMessage(String chatId, int messageId, String html) {}

        @Override
        public void answerCallback(String callbackId, String text) {}

        @Override
        public void setCommands(Map<String, String> commands) {}
    };
}
