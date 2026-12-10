package com.quant.finance.decision.telegram;

import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** /link and /whoami: the commands an unlinked Telegram user may use. */
@Component
@RequiredArgsConstructor
public class AccountCommands implements BotCommandSet {

    private final TelegramLinkService links;

    @Override
    public List<BotCommandSpec> commands() {
        return List.of(
                new BotCommandSpec(
                        "link",
                        "/link CODE",
                        "Link this Telegram account to your EngineUI user",
                        false,
                        true,
                        this::link),
                new BotCommandSpec(
                        "whoami", "/whoami", "Which EngineUI user you are linked to", false, true, this::whoami));
    }

    private BotReply link(BotRequest request) {
        String code = request.required(0, "/link CODE (get the code in EngineUI → Account → Telegram)");
        String username = links.link(code, request.telegramUserId());
        return BotReply.text("✅ Linked to " + Html.bold(username) + ". Send /help for the commands.");
    }

    private BotReply whoami(BotRequest request) {
        if (!request.linked()) {
            return BotReply.text(
                    CommandRouter.NOT_LINKED + "\n\nYour Telegram id: " + Html.code(request.telegramUserId()));
        }
        return BotReply.text("You are " + Html.bold(request.username()) + " (" + Html.esc(request.role())
                + "), Telegram id " + Html.code(request.telegramUserId()) + ".");
    }
}
