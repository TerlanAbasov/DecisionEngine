package com.quant.finance.decision.telegram;

import java.util.List;
import java.util.Map;
import org.telegram.telegrambots.client.okhttp.OkHttpTelegramClient;
import org.telegram.telegrambots.meta.api.methods.AnswerCallbackQuery;
import org.telegram.telegrambots.meta.api.methods.ParseMode;
import org.telegram.telegrambots.meta.api.methods.commands.SetMyCommands;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.methods.updatingmessages.EditMessageText;
import org.telegram.telegrambots.meta.api.objects.commands.BotCommand;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardRow;
import org.telegram.telegrambots.meta.generics.TelegramClient;

/** {@link TelegramApi} over the telegrambots OkHttp client. */
class TelegramClientApi implements TelegramApi {

    private final TelegramClient client;

    TelegramClientApi(String botToken) {
        this.client = new OkHttpTelegramClient(botToken);
    }

    @Override
    public void sendMessage(String chatId, String html, List<List<Button>> rows) throws Exception {
        SendMessage.SendMessageBuilder<?, ?> message = SendMessage.builder()
                .chatId(chatId)
                .text(html)
                .parseMode(ParseMode.HTML)
                .disableWebPagePreview(true);
        InlineKeyboardMarkup keyboard = keyboard(rows);
        if (keyboard != null) {
            message.replyMarkup(keyboard);
        }
        client.execute(message.build());
    }

    @Override
    public void editMessage(String chatId, int messageId, String html, List<List<Button>> rows) throws Exception {
        client.execute(EditMessageText.builder()
                .chatId(chatId)
                .messageId(messageId)
                .text(html)
                .parseMode(ParseMode.HTML)
                .disableWebPagePreview(true)
                .replyMarkup(keyboard(rows))
                .build());
    }

    /** The inline keyboard for {@code rows}; null when there are no buttons. */
    private static InlineKeyboardMarkup keyboard(List<List<Button>> rows) {
        if (rows == null || rows.stream().allMatch(List::isEmpty)) {
            return null;
        }
        List<InlineKeyboardRow> keyboard = rows.stream()
                .filter(row -> !row.isEmpty())
                .map(row -> new InlineKeyboardRow(row.stream()
                        .map(button -> InlineKeyboardButton.builder()
                                .text(button.text())
                                .callbackData(button.data())
                                .build())
                        .toList()))
                .toList();
        return InlineKeyboardMarkup.builder().keyboard(keyboard).build();
    }

    @Override
    public void sendPhoto(String chatId, byte[] png, String captionHtml, List<List<Button>> rows) throws Exception {
        org.telegram.telegrambots.meta.api.methods.send.SendPhoto.SendPhotoBuilder<?, ?> photo =
                org.telegram.telegrambots.meta.api.methods.send.SendPhoto.builder()
                        .chatId(chatId)
                        .photo(new org.telegram.telegrambots.meta.api.objects.InputFile(
                                new java.io.ByteArrayInputStream(png), "chart.png"))
                        .caption(captionHtml)
                        .parseMode(ParseMode.HTML);
        InlineKeyboardMarkup keyboard = keyboard(rows);
        if (keyboard != null) {
            photo.replyMarkup(keyboard);
        }
        client.execute(photo.build());
    }

    @Override
    public void clearButtons(String chatId, int messageId) throws Exception {
        client.execute(org.telegram.telegrambots.meta.api.methods.updatingmessages.EditMessageReplyMarkup.builder()
                .chatId(chatId)
                .messageId(messageId)
                .replyMarkup(InlineKeyboardMarkup.builder().keyboard(List.of()).build())
                .build());
    }

    @Override
    public void answerCallback(String callbackId, String text) throws Exception {
        client.execute(AnswerCallbackQuery.builder()
                .callbackQueryId(callbackId)
                .text(text)
                .build());
    }

    @Override
    public void setCommands(Map<String, String> commands) throws Exception {
        client.execute(SetMyCommands.builder()
                .commands(commands.entrySet().stream()
                        .map(e -> new BotCommand(e.getKey(), e.getValue()))
                        .toList())
                .build());
    }
}
