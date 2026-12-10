package com.quant.finance.decision.telegram;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.quant.finance.decision.auth.AppUserEntity;
import com.quant.finance.decision.auth.AppUserRepository;
import com.quant.finance.decision.auth.Role;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class TelegramLinkServiceTest {

    private final AppUserRepository users = mock(AppUserRepository.class);
    private final MutableClock clock = new MutableClock(Instant.EPOCH);
    private final List<Object> events = new ArrayList<>();
    private final TelegramLinkService service = new TelegramLinkService(users, clock, events::add);

    private AppUserEntity user(String name, boolean enabled) {
        AppUserEntity user = new AppUserEntity();
        user.setUsername(name);
        user.setRole(Role.USER);
        user.setEnabled(enabled);
        when(users.findByUsername(name)).thenReturn(Optional.of(user));
        return user;
    }

    @Test
    void codeLinksOnceAndIsCaseInsensitive() {
        AppUserEntity alice = user("alice", true);
        when(users.findByTelegramUserId(99L)).thenReturn(Optional.empty());
        String code = service.newCode("alice").code();

        assertThat(service.link(" " + code.toLowerCase() + " ", 99)).isEqualTo("alice");
        assertThat(alice.getTelegramUserId()).isEqualTo(99L);
        assertThat(events).hasSize(1);
        assertThatThrownBy(() -> service.link(code, 99)).hasMessageContaining("unknown or expired");
    }

    @Test
    void expiredCodeAndNewerCodeReplaceOlder() {
        user("alice", true);
        String first = service.newCode("alice").code();
        String second = service.newCode("alice").code();
        assertThatThrownBy(() -> service.link(first, 1)).hasMessageContaining("unknown or expired");

        clock.advance(TelegramLinkService.CODE_TTL.plus(Duration.ofSeconds(1)));
        assertThatThrownBy(() -> service.link(second, 1)).hasMessageContaining("unknown or expired");
    }

    @Test
    void refusesATelegramAccountLinkedToSomeoneElseAndDisabledUsers() {
        user("alice", true);
        AppUserEntity bob = user("bob", true);
        bob.setTelegramUserId(5L);
        when(users.findByTelegramUserId(5L)).thenReturn(Optional.of(bob));
        assertThatThrownBy(() -> service.link(service.newCode("alice").code(), 5))
                .hasMessageContaining("another user");

        user("carol", false);
        when(users.findByTelegramUserId(6L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.link(service.newCode("carol").code(), 6))
                .hasMessageContaining("disabled");
    }

    @Test
    void userForIgnoresDisabledAccounts() {
        AppUserEntity dave = user("dave", false);
        when(users.findByTelegramUserId(8L)).thenReturn(Optional.of(dave));
        assertThat(service.userFor(8)).isEmpty();
    }
}
