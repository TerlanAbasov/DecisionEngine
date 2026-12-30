package com.quant.finance.decision.autotrade;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.quant.finance.decision.client.ExecutionEngineClient;
import feign.FeignException;
import feign.Request;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class CommandSenderTest {

    private static final TradeCommand BUY = new TradeCommand(
            TradeCommand.Side.BUY,
            "AAPL",
            "trend",
            TradeCommand.Side.BUY,
            1,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null);

    private ExecutionEngineClient api;
    private CommandSender sender;

    @BeforeEach
    void setUp() {
        api = mock(ExecutionEngineClient.class);
        sender = new CommandSender(api);
    }

    @Test
    void acceptedJsonIsSentWithTheTraceId() {
        when(api.command(any()))
                .thenReturn("{\"status\":\"ACCEPTED\",\"message\":\"📊 Symbol will be bought\",\"traceId\":\"abc\"}");

        CommandSender.SendResult result = sender.send(BUY);

        assertThat(result.status()).isEqualTo(CommandStatus.SENT);
        assertThat(result.message()).isEqualTo("📊 Symbol will be bought [trace abc]");
    }

    @Test
    void unprocessableIsRejectedWithTheEnginesReason() {
        when(api.command(any()))
                .thenThrow(httpError(
                        422, "{\"status\":\"REJECTED\",\"message\":\"❌ Strategy 'x' not found\",\"traceId\":\"t1\"}"));

        CommandSender.SendResult result = sender.send(BUY);

        assertThat(result.status()).isEqualTo(CommandStatus.REJECTED);
        assertThat(result.message()).isEqualTo("HTTP 422: ❌ Strategy 'x' not found [trace t1]");
    }

    @Test
    void refusedTokenIsAFailureThatNamesTheSecret() {
        when(api.command(any())).thenThrow(httpError(401, ""));

        CommandSender.SendResult result = sender.send(BUY);

        assertThat(result.status()).isEqualTo(CommandStatus.FAILED);
        assertThat(result.message()).contains("JWT secret");
    }

    @Test
    void serverErrorIsAFailure() {
        when(api.command(any())).thenThrow(httpError(500, "{\"status\":\"FAILED\",\"message\":\"boom\"}"));

        assertThat(sender.send(BUY).status()).isEqualTo(CommandStatus.FAILED);
    }

    @Test
    void plainTextRepliesFromOlderEnginesStillWork() {
        when(api.command(any())).thenReturn("❌ Quantity check failed");
        assertThat(sender.send(BUY).status()).isEqualTo(CommandStatus.REJECTED);

        when(api.command(any())).thenReturn("📊 Symbol will be sold");
        assertThat(sender.send(BUY).status()).isEqualTo(CommandStatus.SENT);
    }

    @Test
    void nonEngineJsonIsKeptAsTheMessage() {
        assertThat(CommandSender.parse("{\"error\":\"x\"}").message()).isEqualTo("{\"error\":\"x\"}");
        assertThat(CommandSender.parse(null).message()).isEmpty();
    }

    private static FeignException httpError(int status, String body) {
        Request request = Request.create(
                Request.HttpMethod.POST,
                "http://ee/api/v1/trades/command",
                Map.of(),
                null,
                StandardCharsets.UTF_8,
                null);
        return FeignException.errorStatus(
                "command",
                feign.Response.builder()
                        .status(status)
                        .request(request)
                        .headers(Map.of())
                        .body(body, StandardCharsets.UTF_8)
                        .build());
    }

    @Test
    void ignoredIsANoteNotARefusal() {
        when(api.command(any()))
                .thenReturn("{\"status\":\"IGNORED\",\"message\":\"ℹ️ Already short 12254 MULL: SELL from kama_trend"
                        + " ignored (it would add to the position)\",\"traceId\":\"t1\"}");

        CommandSender.SendResult result = sender.send(BUY);

        assertThat(result.status()).isEqualTo(CommandStatus.IGNORED);
        assertThat(result.message()).startsWith("ℹ️ Already short 12254 MULL");
        assertThat(sender.sendOrThrow(BUY)).startsWith("ℹ️ Already short"); // a hand-forward is not an error either
    }
}
