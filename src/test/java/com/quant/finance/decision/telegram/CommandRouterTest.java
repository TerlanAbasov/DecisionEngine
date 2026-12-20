package com.quant.finance.decision.telegram;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.quant.finance.decision.auth.AppUserEntity;
import com.quant.finance.decision.auth.Role;
import com.quant.finance.decision.config.ApplicationProperties;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class CommandRouterTest {

    private final TelegramLinkService links = mock(TelegramLinkService.class);
    private final Confirmations confirmations = new Confirmations(new MutableClock(Instant.EPOCH));
    private final AtomicReference<BotRequest> seen = new AtomicReference<>();
    private CommandRouter router;

    @BeforeEach
    void setUp() {
        ApplicationProperties properties = new ApplicationProperties();
        properties.getTelegram().setBotUsername("DecisionEngineBot");
        AppUserEntity alice = new AppUserEntity();
        alice.setUsername("alice");
        alice.setRole(Role.ADMIN);
        when(links.userFor(anyLong())).thenReturn(Optional.empty());
        when(links.userFor(42L)).thenReturn(Optional.of(alice));
        BotCommandSet set = () -> List.of(
                BotCommandSpec.of("echo", "/echo X", "Echo", r -> {
                    seen.set(r);
                    return BotReply.text("echo " + r.args());
                }),
                BotCommandSpec.of("danger", "/danger", "Ask first", r -> BotReply.confirm("Do danger", () -> "did it")),
                BotCommandSpec.of(
                        "buttons",
                        "/buttons",
                        "Buttons",
                        r -> BotReply.menu("Pick one", List.of(List.of(BotReply.command("Danger", "danger"))))),
                BotCommandSpec.of("bad", "/bad", "Fails", r -> {
                    throw new IllegalArgumentException("nope <x>");
                }),
                BotCommandSpec.of("boom", "/boom", "Crashes", r -> {
                    throw new NullPointerException("npe");
                }));
        TelegramMenu menu = new TelegramMenu(
                mock(com.quant.finance.decision.service.StrategyService.class),
                mock(SignalWatchService.class),
                mock(com.quant.finance.decision.service.UniverseService.class));
        router = new CommandRouter(
                List.of(set), mock(TelegramSender.class), confirmations, links, properties, menu, new ButtonCommands());
    }

    @AfterEach
    void tearDown() {
        router.shutdown();
    }

    @Test
    void runsALinkedUsersCommandWithArgsAndBotSuffix() {
        CommandRouter.Outgoing out = router.process("-100", 42, "/ECHO@DecisionEngineBot a  b");

        assertThat(out.html()).isEqualTo("echo [a, b]");
        assertThat(out.chatId()).isEqualTo("-100");
        assertThat(seen.get().username()).isEqualTo("alice");
        assertThat(seen.get().role()).isEqualTo(Role.ADMIN);
    }

    @Test
    void aMenuReplyCarriesButtonsThatRunCommands() {
        CommandRouter.Outgoing out = router.process("-100", 42, "/buttons");

        assertThat(out.html()).isEqualTo("Pick one");
        assertThat(out.buttons().get(0))
                .extracting(TelegramApi.Button::data)
                .containsExactly(CommandRouter.RUN + "danger");
    }

    @Test
    void aMenuButtonsCommandStillAsksForConfirmation() {
        CommandRouter.Outgoing out = router.process("-100", 42, "/danger");

        assertThat(out.html()).isEqualTo("❓ Do danger?");
        assertThat(out.buttons().get(0)).hasSize(2);
    }

    @Test
    void menuShowsTheSectionsAsButtons() {
        CommandRouter.Outgoing out = router.process("-100", 42, "/menu");

        assertThat(out.html()).contains("DecisionEngine");
        assertThat(out.buttons())
                .flatExtracting(row -> row)
                .extracting(TelegramApi.Button::data)
                .contains(TelegramMenu.CAT + "AUTO", TelegramMenu.CAT + "ENGINE");
    }

    @Test
    void startShowsTheMenuToLinkedUsersOnly() {
        assertThat(router.process("1", 42, "/start").buttons()).isNotEmpty();
        assertThat(router.process("1", 7, "/start").buttons()).isEmpty();
        assertThat(router.process("1", 7, "/menu").html()).isEqualTo(CommandRouter.NOT_LINKED);
    }

    @Test
    void ignoresTextAndCommandsForOtherBots() {
        assertThat(router.process("1", 42, "hello")).isNull();
        assertThat(router.process("1", 42, "/echo@ExecutionEngineBot x")).isNull();
        assertThat(router.process("1", 42, "/")).isNull();
    }

    @Test
    void unlinkedUsersOnlyGetPublicCommands() {
        assertThat(router.process("1", 7, "/echo x").html()).isEqualTo(CommandRouter.NOT_LINKED);
        assertThat(seen.get()).isNull();
        assertThat(router.process("1", 7, "/start").html()).contains("Your Telegram id: <code>7</code>");
        assertThat(router.process("1", 7, "/help").html())
                .doesNotContain("/echo")
                .contains("/help");
    }

    @Test
    void unknownCommandsAreNamed() {
        assertThat(router.process("1", 42, "/nope").html()).contains("Unknown command /nope");
    }

    @Test
    void commandsThatAskFirstGetButtonsAndRunOnConfirm() {
        CommandRouter.Outgoing out = router.process("1", 42, "/danger");

        assertThat(out.html()).isEqualTo("❓ Do danger?");
        assertThat(out.buttons().get(0)).hasSize(2);
        String confirm = out.buttons().get(0).get(0).data();
        assertThat(confirm).startsWith(Confirmations.CONFIRM);
        assertThat(confirmations.answer(confirm, 42).html()).isEqualTo("did it");
    }

    @Test
    void errorsBecomeEscapedWarnings() {
        assertThat(router.process("1", 42, "/bad").html()).isEqualTo("⚠️ nope &lt;x&gt;");
        assertThat(router.process("1", 42, "/boom").html()).startsWith("⚠️ /boom failed: NullPointerException");
    }

    @Test
    void menuListsEveryCommand() {
        assertThat(router.menu()).containsKeys("start", "help", "echo", "danger");
    }

    @Test
    void startAndMenuHeadTheCommandMenu() {
        assertThat(router.menu().keySet()).startsWith("start", "menu");
    }
}
