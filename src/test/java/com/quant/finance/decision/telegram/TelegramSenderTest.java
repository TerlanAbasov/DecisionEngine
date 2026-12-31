package com.quant.finance.decision.telegram;

import static org.assertj.core.api.Assertions.assertThat;

import com.quant.finance.decision.config.ApplicationProperties;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.telegram.telegrambots.meta.api.objects.ApiResponse;
import org.telegram.telegrambots.meta.exceptions.TelegramApiRequestException;

class TelegramSenderTest {

    /** Records what would have been sent; refuses the first message with a parse error when asked to. */
    static final class RecordingApi implements TelegramApi {
        final List<String> sent = new ArrayList<>();
        boolean refuseHtmlOnce;

        @Override
        public synchronized void sendMessage(String chatId, String html, List<List<Button>> rows) throws Exception {
            if (refuseHtmlOnce) {
                refuseHtmlOnce = false;
                throw new TelegramApiRequestException(
                        "refused",
                        ApiResponse.builder()
                                .ok(false)
                                .errorCode(400)
                                .errorDescription("Bad Request: can't parse entities")
                                .build());
            }
            sent.add(chatId + ":" + html);
        }

        @Override
        public void editMessage(String chatId, int messageId, String html, List<List<Button>> rows) {}

        @Override
        public void answerCallback(String callbackId, String text) {}

        @Override
        public void setCommands(Map<String, String> commands) {}

        @Override
        public synchronized void sendPhoto(String chatId, byte[] png, String captionHtml, List<List<Button>> rows) {
            sent.add(chatId + ":photo:" + captionHtml);
        }

        @Override
        public void clearButtons(String chatId, int messageId) {}
    }

    private static ApplicationProperties properties(boolean enabled) {
        ApplicationProperties properties = new ApplicationProperties();
        properties.getTelegram().setEnabled(enabled);
        properties.getTelegram().setNotifyChatId("-100");
        return properties;
    }

    @Test
    void switchedOffNotificationsAreNotSentButRepliesStillAre() throws Exception {
        RecordingApi api = new RecordingApi();
        ApplicationProperties properties = properties(true);
        properties.getTelegram().setNotificationsEnabled(false);
        TelegramSender sender = new TelegramSender(api, properties, new MutableClock(Instant.EPOCH));

        sender.notify("<b>alert</b>");
        sender.send("42", "reply", List.of());
        sender.shutdown();

        assertThat(api.sent).containsExactly("42:reply");
    }

    @Test
    void notifiesTheConfiguredChat() throws Exception {
        RecordingApi api = new RecordingApi();
        TelegramSender sender = new TelegramSender(api, properties(true), new MutableClock(Instant.EPOCH));

        sender.notify("<b>hi</b>");
        sender.shutdown();

        assertThat(api.sent).containsExactly("-100:<b>hi</b>");
    }

    @Test
    void sendsNothingWhileDisabled() throws Exception {
        RecordingApi api = new RecordingApi();
        TelegramSender sender = new TelegramSender(api, properties(false), new MutableClock(Instant.EPOCH));

        sender.notify("hi");
        sender.send("1", "hi", List.of());
        sender.shutdown();

        assertThat(api.sent).isEmpty();
    }

    @Test
    void throttleAllowsOncePerWindowPerKey() {
        MutableClock clock = new MutableClock(Instant.EPOCH);
        TelegramSender sender = new TelegramSender(new RecordingApi(), properties(true), clock);

        assertThat(sender.allow("a", Duration.ofMinutes(15))).isTrue();
        assertThat(sender.allow("a", Duration.ofMinutes(15))).isFalse();
        assertThat(sender.allow("b", Duration.ofMinutes(15))).isTrue();
        clock.advance(Duration.ofMinutes(15));
        assertThat(sender.allow("a", Duration.ofMinutes(15))).isTrue();
    }

    @Test
    void htmlTelegramCannotParseIsResentAsPlainText() throws Exception {
        RecordingApi api = new RecordingApi();
        api.refuseHtmlOnce = true;
        TelegramSender sender = new TelegramSender(api, properties(true), new MutableClock(Instant.EPOCH));

        sender.notify("<b>AAPL</b> <i");
        sender.shutdown();

        assertThat(api.sent).containsExactly("-100:AAPL &lt;i");
    }

    @Test
    void longMessagesAreCut() {
        String cut = TelegramSender.truncated("x".repeat(5000));
        assertThat(cut).hasSize(TelegramSender.MAX_LENGTH + 2).endsWith("\n…");
    }
}
