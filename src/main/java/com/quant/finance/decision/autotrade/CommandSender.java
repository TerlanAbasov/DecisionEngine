package com.quant.finance.decision.autotrade;

import com.quant.finance.decision.client.ExecutionEngineClient;
import feign.FeignException;
import java.util.Locale;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Sends one command to ExecutionEngine and classifies the answer. ExecutionEngine replies with JSON
 * {status: ACCEPTED|IGNORED|REJECTED|FAILED, message, traceId} and 200 / 422 (refused by a rule) / 403 (not allowed for
 * DecisionEngine) / 401 (token refused) / 500. Older ExecutionEngines answered plain text; that still works.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class CommandSender {

    record SendResult(CommandStatus status, String message) {}

    /** What ExecutionEngine said: its status (null for a plain-text reply), message and trace id. */
    record Reply(String status, String message, String traceId) {}

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final ExecutionEngineClient api;

    SendResult send(TradeCommand command) {
        try {
            Reply reply = parse(api.command(command));
            CommandStatus status = reply.status() != null
                    ? fromEngineStatus(reply.status())
                    : (isRefusal(reply.message()) ? CommandStatus.REJECTED : CommandStatus.SENT);
            log.info(
                    "ExecutionEngine {} {} x{} ({}): {} {} [trace {}]",
                    command.command(),
                    command.identifier(),
                    command.quantity(),
                    command.strategy(),
                    status,
                    reply.message(),
                    reply.traceId());
            return new SendResult(status, withTrace(reply));
        } catch (FeignException e) {
            if (e.status() == 401) {
                log.error(
                        "ExecutionEngine refused DecisionEngine's token for {} {}",
                        command.command(),
                        command.identifier());
                return new SendResult(
                        CommandStatus.FAILED,
                        "ExecutionEngine refused DecisionEngine's token (HTTP 401): both apps need the same JWT secret");
            }
            if (e.status() >= 400) {
                Reply reply = parse(e.contentUTF8());
                // 5xx: something broke while handling it, so it may or may not have done anything
                CommandStatus status = e.status() >= 500 ? CommandStatus.FAILED : CommandStatus.REJECTED;
                log.error(
                        "ExecutionEngine answered HTTP {} to {} {}: {}",
                        e.status(),
                        command.command(),
                        command.identifier(),
                        reply.message());
                String message = "HTTP " + e.status() + (reply.message().isBlank() ? "" : ": " + withTrace(reply));
                return new SendResult(status, message);
            }
            log.error(
                    "No answer from ExecutionEngine for {} {}: {}",
                    command.command(),
                    command.identifier(),
                    e.getMessage());
            return new SendResult(
                    CommandStatus.FAILED,
                    "No answer from ExecutionEngine (" + e.getMessage() + "); the command may or may not have arrived");
        } catch (RuntimeException e) {
            log.error("Could not send {} {} to ExecutionEngine", command.command(), command.identifier(), e);
            return new SendResult(CommandStatus.FAILED, String.valueOf(e.getMessage()));
        }
    }

    public String sendOrThrow(TradeCommand command) {
        SendResult result = send(command);
        if (result.status() != CommandStatus.SENT && result.status() != CommandStatus.IGNORED) {
            throw new ExecutionEngineException(result.message());
        }
        return result.message();
    }

    /** Reads ExecutionEngine's JSON reply; anything else (old plain-text replies, HTML error pages) is the message. */
    static Reply parse(String body) {
        if (body == null || body.isBlank()) {
            return new Reply(null, "", null);
        }
        String trimmed = body.trim();
        if (trimmed.startsWith("{")) {
            try {
                JsonNode node = JSON.readTree(trimmed);
                String status = text(node, "status");
                String message = text(node, "message");
                if (message != null) {
                    return new Reply(status, message, text(node, "traceId"));
                }
            } catch (JacksonException ignored) {
                // not ExecutionEngine's JSON: fall through and use the body as it is
            }
        }
        return new Reply(null, trimmed, null);
    }

    private static CommandStatus fromEngineStatus(String status) {
        return switch (status.toUpperCase(Locale.ROOT)) {
            case "ACCEPTED" -> CommandStatus.SENT;
            case "REJECTED" -> CommandStatus.REJECTED;
            case "IGNORED" -> CommandStatus.IGNORED;
            default -> CommandStatus.FAILED;
        };
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value == null || value.isNull() ? null : value.asString();
    }

    private static String withTrace(Reply reply) {
        return reply.traceId() == null ? reply.message() : reply.message() + " [trace " + reply.traceId() + "]";
    }

    private static boolean isRefusal(String reply) {
        if (reply == null) {
            return false;
        }
        String text = reply.trim().toLowerCase(Locale.ROOT);
        return text.contains("❌") || text.startsWith("unknown command");
    }
}
