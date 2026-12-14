package com.quant.finance.decision.telegram;

import java.util.List;
import java.util.Map;

/** The few Telegram Bot API calls DecisionEngine makes; a seam so the rest can be tested without Telegram. */
public interface TelegramApi {

    /** An inline button: {@code data} comes back in the callback when it is pressed. */
    record Button(String text, String data) {}

    /** Sends {@code html} with {@code rows} of buttons (none when empty). */
    void sendMessage(String chatId, String html, List<List<Button>> rows) throws Exception;

    /** Replaces a message's text and buttons ({@code rows} empty: the buttons go away). */
    void editMessage(String chatId, int messageId, String html, List<List<Button>> rows) throws Exception;

    void answerCallback(String callbackId, String text) throws Exception;

    /** Sends a PNG with an HTML caption and buttons. */
    void sendPhoto(String chatId, byte[] png, String captionHtml, List<List<Button>> rows) throws Exception;

    /** Takes a message's buttons away, leaving its text. */
    void clearButtons(String chatId, int messageId) throws Exception;

    /** The command menu Telegram shows: name -> description. */
    void setCommands(Map<String, String> commands) throws Exception;

    /** Used while application.telegram.enabled is false: nothing leaves the app. */
    TelegramApi DISABLED = new TelegramApi() {
        @Override
        public void sendMessage(String chatId, String html, List<List<Button>> rows) {}

        @Override
        public void editMessage(String chatId, int messageId, String html, List<List<Button>> rows) {}

        @Override
        public void answerCallback(String callbackId, String text) {}

        @Override
        public void sendPhoto(String chatId, byte[] png, String captionHtml, List<List<Button>> rows) {}

        @Override
        public void clearButtons(String chatId, int messageId) {}

        @Override
        public void setCommands(Map<String, String> commands) {}
    };
}
