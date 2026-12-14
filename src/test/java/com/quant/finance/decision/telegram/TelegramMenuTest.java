package com.quant.finance.decision.telegram;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.quant.finance.decision.dto.Dtos.StrategyDto;
import com.quant.finance.decision.service.StrategyService;
import com.quant.finance.decision.service.UniverseService;
import com.quant.finance.decision.telegram.TelegramApi.Button;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class TelegramMenuTest {

    private final StrategyService strategies = mock(StrategyService.class);
    private final SignalWatchService watches = mock(SignalWatchService.class);
    private final UniverseService universe = mock(UniverseService.class);
    private final TelegramMenu menu = new TelegramMenu(strategies, watches, universe);

    @Test
    void homeLeadsToEverySection() {
        assertThat(data(menu.home().rows()))
                .containsExactly(
                        "mn:c:AUTO",
                        "mn:c:LIVE",
                        "mn:c:SIGNALS",
                        "mn:c:STRATEGIES",
                        "mn:c:BACKTESTS",
                        "mn:c:UNIVERSE",
                        "mn:c:ENGINE",
                        "mn:c:ACCOUNT");
    }

    @Test
    void aSectionRunsCommandsAndOpensPickers() {
        TelegramMenu.Screen signals = menu.screen("mn:c:SIGNALS").orElseThrow();

        assertThat(signals.html()).contains("Signals");
        assertThat(data(signals.rows()))
                .containsExactly(
                        "run:signals", "run:scan", "run:watches", "mn:p:WATCH:0", "mn:p:UNWATCH:0", TelegramMenu.HOME);
    }

    @Test
    void everyPickerHasAWayBack() {
        when(strategies.list(false)).thenReturn(List.of(strategy("rsi", true)));
        for (TelegramMenu.Picker picker : TelegramMenu.Picker.values()) {
            assertThat(picker.back).as(picker.name()).isNotNull();
            String suffix = picker.parent == null ? "" : ":0";
            TelegramMenu.Screen page =
                    menu.screen("mn:p:" + picker.name() + ":0" + suffix).orElseThrow();
            String back = picker.parent == null ? "mn:c:" + picker.back.name() : "mn:p:" + picker.parent + ":0";
            assertThat(data(page.rows())).as(picker.name()).last().isEqualTo(back);
        }
    }

    @Test
    void watchPicksAnEnabledStrategyThenTheUniverseOrASymbol() {
        when(strategies.list(false)).thenReturn(List.of(strategy("macd", false), strategy("rsi", true)));
        when(universe.get()).thenReturn(List.of("MSFT", "AAPL"));

        TelegramMenu.Screen first = menu.screen("mn:p:WATCH:0").orElseThrow();
        assertThat(first.rows())
                .flatExtracting(row -> row)
                .extracting(Button::text)
                .containsExactly("rsi", "⬅ Signals");
        assertThat(data(first.rows()).get(0)).isEqualTo("mn:p:WATCH_ON:0:0");

        TelegramMenu.Screen second = menu.screen("mn:p:WATCH_ON:0:0").orElseThrow();
        assertThat(second.html()).contains("<code>rsi</code>");
        assertThat(second.rows().get(0)).extracting(Button::text).containsExactly("🌐 Whole universe", "AAPL", "MSFT");

        assertThat(menu.command("mn:do:WATCH_ON:0:*")).contains("watch rsi");
        assertThat(menu.command("mn:do:WATCH_ON:0:AAPL")).contains("watch rsi AAPL");
        assertThat(menu.command("mn:do:WATCH_ON:0:TSLA")).isEmpty();
        assertThat(menu.command("mn:do:WATCH_ON:1:AAPL")).isEmpty();
    }

    @Test
    void forwardPicksAnEnabledStrategyThenASymbol() {
        when(strategies.list(false)).thenReturn(List.of(strategy("rsi", true)));
        when(universe.get()).thenReturn(List.of("AAPL"));

        assertThat(data(menu.screen("mn:p:FORWARD_ON:0:0").orElseThrow().rows()))
                .startsWith("mn:do:FORWARD_ON:0:AAPL");
        assertThat(menu.command("mn:do:FORWARD_ON:0:AAPL")).contains("forward rsi AAPL");
        assertThat(menu.command("mn:do:FORWARD_ON:0:*")).isEmpty();
    }

    @Test
    void backtestPicksAnyStrategyThenAPeriod() {
        when(strategies.list(false)).thenReturn(List.of(strategy("macd", false), strategy("rsi", true)));

        TelegramMenu.Screen periods = menu.screen("mn:p:BACKTEST_DAYS:0:0").orElseThrow();
        assertThat(periods.html()).contains("<code>macd</code>");
        assertThat(periods.rows())
                .flatExtracting(row -> row)
                .extracting(Button::text)
                .containsExactly("30 days", "90 days", "180 days", "1 year", "2 years", "⬅ Back");

        assertThat(menu.command("mn:do:BACKTEST_DAYS:0:365")).contains("backtest macd 365");
        assertThat(menu.command("mn:do:BACKTEST_DAYS:1:30")).contains("backtest rsi 30");
        assertThat(menu.command("mn:do:BACKTEST_DAYS:0:999")).isEmpty();
    }

    @Test
    void aFirstListIsNotACommandAndASecondListNeedsItsStrategy() {
        when(strategies.list(false)).thenReturn(List.of(strategy("rsi", true)));

        assertThat(menu.command("mn:do:WATCH:0")).isEmpty();
        assertThat(menu.screen("mn:p:WATCH_ON:0")).isEmpty();
        assertThat(menu.screen("mn:p:WATCH:0:0")).isEmpty();
        assertThat(menu.screen("mn:p:WATCH_ON:0:5").orElseThrow().html()).contains("no longer in the list");
    }

    @Test
    void secondListsKeepTheirStrategyWhenPaging() {
        when(strategies.list(false)).thenReturn(List.of(strategy("rsi", true)));
        when(universe.get())
                .thenReturn(IntStream.range(0, 30).mapToObj(i -> "S" + i).toList());

        TelegramMenu.Screen first = menu.screen("mn:p:FORWARD_ON:0:0").orElseThrow();

        assertThat(data(first.rows())).contains("mn:p:FORWARD_ON:1:0");
    }

    @Test
    void strategiesArePagedAndTogglingPicksTheOppositeState() {
        List<StrategyDto> all = IntStream.range(0, 12)
                .mapToObj(i -> strategy(String.format("s%02d", i), i % 2 == 0))
                .toList();
        when(strategies.list(false)).thenReturn(all);

        TelegramMenu.Screen first = menu.screen("mn:p:STRATEGY:0").orElseThrow();
        assertThat(first.html()).contains("Page 1 of 2");
        assertThat(first.rows().get(0)).extracting(Button::text).containsExactly("✅ s00", "⏸ s01");
        assertThat(data(first.rows())).contains("mn:p:STRATEGY:1").doesNotContain("mn:p:STRATEGY:-1");

        TelegramMenu.Screen second = menu.screen("mn:p:STRATEGY:1").orElseThrow();
        assertThat(data(second.rows())).contains("mn:do:STRATEGY:10", "mn:do:STRATEGY:11", "mn:p:STRATEGY:0");

        assertThat(menu.command("mn:do:STRATEGY:0")).contains("strategy s00 off");
        assertThat(menu.command("mn:do:STRATEGY:1")).contains("strategy s01 on");
        assertThat(menu.command("mn:do:STRATEGY:99")).isEmpty();
    }

    @Test
    void watchesAreStoppedByTheirId() {
        SignalWatchEntity everywhere = watch(1L, "rsi", null);
        SignalWatchEntity onApple = watch(2L, "macd", "AAPL");
        when(watches.list()).thenReturn(List.of(everywhere, onApple));

        TelegramMenu.Screen page = menu.screen("mn:p:UNWATCH:0").orElseThrow();

        assertThat(page.rows())
                .flatExtracting(row -> row)
                .extracting(Button::text)
                .contains("rsi · universe", "macd · AAPL");
        assertThat(menu.command("mn:do:UNWATCH:1")).contains("unwatch rsi");
        assertThat(menu.command("mn:do:UNWATCH:2")).contains("unwatch macd AAPL");
        assertThat(menu.command("mn:do:UNWATCH:3")).isEmpty();
    }

    @Test
    void symbolsAreRefreshedOrRemovedOnlyWhenInTheUniverse() {
        when(universe.get()).thenReturn(List.of("MSFT", "AAPL"));

        TelegramMenu.Screen page = menu.screen("mn:p:REMOVE:0").orElseThrow();

        assertThat(page.rows().get(0)).extracting(Button::text).containsExactly("AAPL", "MSFT");
        assertThat(menu.command("mn:do:PULL:AAPL")).contains("pull AAPL");
        assertThat(menu.command("mn:do:REMOVE:MSFT")).contains("universe_remove MSFT");
        assertThat(menu.command("mn:do:REMOVE:TSLA")).isEmpty();
    }

    @Test
    void emptyListsSaySo() {
        assertThat(menu.screen("mn:p:UNWATCH:0").orElseThrow().html()).contains("Nothing is watched");
        assertThat(menu.screen("mn:p:PULL:0").orElseThrow().html()).contains("universe is empty");
    }

    @Test
    void callbackDataFitsTelegramsLimit() {
        when(strategies.list(false)).thenReturn(List.of(strategy("a".repeat(120), true)));
        when(universe.get()).thenReturn(List.of("BRK.B"));
        for (String screen : List.of(
                "mn:home",
                "mn:p:STRATEGY:0",
                "mn:p:PULL:0",
                "mn:p:REMOVE:0",
                "mn:p:WATCH:0",
                "mn:p:WATCH_ON:0:0",
                "mn:p:FORWARD_ON:0:0",
                "mn:p:BACKTEST_DAYS:0:0")) {
            assertThat(data(menu.screen(screen).orElseThrow().rows()))
                    .allSatisfy(d -> assertThat(d.getBytes(java.nio.charset.StandardCharsets.UTF_8).length)
                            .isLessThanOrEqualTo(64));
        }
        for (TelegramMenu.Category category : TelegramMenu.Category.values()) {
            assertThat(data(menu.screen("mn:c:" + category.name()).orElseThrow().rows()))
                    .allSatisfy(d -> assertThat(d.length()).isLessThanOrEqualTo(64));
        }
    }

    @Test
    void unknownDataShowsNothing() {
        assertThat(menu.screen("mn:c:NOPE")).isEmpty();
        assertThat(menu.screen("mn:p:NOPE:0")).isEmpty();
        assertThat(menu.command("mn:do:NOPE:1")).isEmpty();
    }

    private static List<String> data(List<List<Button>> rows) {
        return rows.stream().flatMap(List::stream).map(Button::data).toList();
    }

    private static SignalWatchEntity watch(Long id, String strategy, String symbol) {
        SignalWatchEntity watch = new SignalWatchEntity();
        watch.setId(id);
        watch.setStrategy(strategy);
        watch.setSymbol(symbol);
        return watch;
    }

    private static StrategyDto strategy(String name, boolean enabled) {
        return new StrategyDto(
                name, "cat", "LONG", "LONG", "", enabled, false, 1.0, false, null, List.of(), false, null, null, false,
                null, null, Map.of(), Map.of(), List.of());
    }
}
