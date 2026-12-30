package com.quant.finance.decision.autotrade;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.quant.finance.decision.autotrade.AutoTradeSettings.OrderType;
import com.quant.finance.decision.autotrade.AutoTradeSettings.TimeInForce;
import com.quant.finance.decision.autotrade.MarketCalendar.Sessions;
import com.quant.finance.decision.autotrade.MarketCalendar.Window;
import com.quant.finance.decision.autotrade.TradeCommand.Side;
import com.quant.finance.decision.autotrade.TradingSession.Mode;
import com.quant.finance.decision.client.ExecutionEngineClient;
import com.quant.finance.decision.engine.Timeframe;
import com.quant.finance.decision.event.Events.AutoTradeSessionOpenedEvent;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class SessionGateTest {

    private static final LocalDate TUE = LocalDate.of(2026, 12, 29);
    private static final LocalDate WED = LocalDate.of(2026, 12, 30);
    private static final LocalDate MON = LocalDate.of(2027, 1, 4); // 31 Dec a half day, 1 Jan closed

    /** IB's calendar around new year: no session on Friday 1 January. */
    private static final Sessions IB = new Sessions(
            List.of(day(TUE, 9, 30, 16), day(WED, 9, 30, 16), day(MON, 9, 30, 16)),
            List.of(day(TUE, 4, 0, 20), day(WED, 4, 0, 20), day(MON, 4, 0, 20)),
            true);

    private final List<Object> published = new ArrayList<>();

    private static Window day(LocalDate date, int hour, int minute, int endHour) {
        return MarketCalendar.window(date, LocalTime.of(hour, minute), LocalTime.of(endHour, 0));
    }

    private static Instant ny(LocalDate date, int hour, int minute) {
        return date.atTime(hour, minute).atZone(MarketCalendar.NEW_YORK).toInstant();
    }

    private SessionGate gate(Instant now) {
        MarketCalendar calendar = mock(MarketCalendar.class);
        when(calendar.sessions()).thenReturn(IB);
        return new SessionGate(calendar, Clock.fixed(now, ZoneOffset.UTC), published::add);
    }

    private static AutoTradeSettings settings(TradingSession session) {
        return new AutoTradeSettings(
                true, Instant.EPOCH, 1, OrderType.LMT, TimeInForce.DAY, List.of(), List.of(), 25, session);
    }

    private static AutoTradeSettings regular() {
        return settings(TradingSession.defaults());
    }

    /** A 15-minute bar that closed at {@code closedAt}. */
    private static Flip m15(Instant closedAt) {
        return new Flip("kalman_trend", "TQQQ", Timeframe.M15, Side.BUY, closedAt.minusSeconds(900), 1, 1, 1, 1);
    }

    @Test
    void overnightAndPreMarketSignalsAreHeldWithTheNextOpen() {
        Instant preMarket = ny(WED, 6, 29);
        SessionGate.Decision decision = gate(preMarket).check(regular(), m15(preMarket));

        assertFalse(decision.allowed());
        assertEquals("Outside the trading session (Regular hours); it opens Wed 30 Dec 09:35 ET", decision.reason());
    }

    @Test
    void theBuffersKeepTheFirstAndLastMinutesOut() {
        assertFalse(gate(ny(WED, 9, 34)).check(regular(), m15(ny(WED, 9, 34))).allowed());
        assertTrue(gate(ny(WED, 9, 46)).check(regular(), m15(ny(WED, 9, 45))).allowed());
        assertTrue(gate(ny(WED, 15, 49)).check(regular(), m15(ny(WED, 15, 45))).allowed());
        assertFalse(gate(ny(WED, 15, 51)).check(regular(), m15(ny(WED, 15, 45))).allowed());
    }

    @Test
    void anIntradayBarThatClosedBeforeTheWindowIsNotSentAtTheOpen() {
        SessionGate.Decision decision = gate(ny(WED, 9, 36)).check(regular(), m15(ny(WED, 9, 30)));

        assertFalse(decision.allowed());
        assertTrue(decision.reason().contains("waiting for a fresh signal"), decision.reason());
    }

    @Test
    void aDailyBarCompletedOvernightGoesOutAtTheOpen() {
        Flip daily = new Flip(
                "donchian", "TQQQ", Timeframe.D1, Side.SELL, Instant.parse("2026-12-29T00:00:00Z"), 1, 1, 1, 1);

        assertTrue(gate(ny(WED, 9, 40)).check(regular(), daily).allowed());
    }

    @Test
    void aHolidayFromIbKeepsTheWindowClosedUntilTheNextTradingDay() {
        Instant newYearsDay = ny(LocalDate.of(2027, 1, 1), 11, 0);
        SessionGate.Decision decision = gate(newYearsDay).check(regular(), m15(newYearsDay));

        assertFalse(decision.allowed());
        assertTrue(decision.reason().endsWith("opens Mon 4 Jan 09:35 ET"), decision.reason());
    }

    @Test
    void extendedHoursSendPreMarketSignalsWithOutsideRthAndRegularOnesWithout() {
        AutoTradeSettings extended = settings(new TradingSession(Mode.EXTENDED, null, null, 5, 10));

        SessionGate.Decision preMarket = gate(ny(WED, 7, 1)).check(extended, m15(ny(WED, 7, 0)));
        SessionGate.Decision midday = gate(ny(WED, 12, 1)).check(extended, m15(ny(WED, 12, 0)));

        assertTrue(preMarket.allowed());
        assertTrue(preMarket.outsideRth());
        assertTrue(midday.allowed());
        assertFalse(midday.outsideRth());
        assertFalse(gate(ny(WED, 21, 0)).check(extended, m15(ny(WED, 21, 0))).allowed());
    }

    @Test
    void aCustomWindowAppliesOnTradingDaysOnly() {
        AutoTradeSettings custom =
                settings(new TradingSession(Mode.CUSTOM, LocalTime.of(10, 0), LocalTime.of(15, 0), 0, 0));

        assertFalse(gate(ny(WED, 9, 50)).check(custom, m15(ny(WED, 9, 45))).allowed());
        assertTrue(gate(ny(WED, 10, 16)).check(custom, m15(ny(WED, 10, 15))).allowed());
        assertFalse(gate(ny(WED, 15, 1)).check(custom, m15(ny(WED, 15, 0))).allowed());
    }

    @Test
    void alwaysHasNoWindow() {
        AutoTradeSettings always = settings(new TradingSession(Mode.ALWAYS, null, null, 5, 10));

        assertTrue(gate(ny(WED, 2, 0)).check(always, m15(ny(WED, 2, 0))).allowed());
    }

    @Test
    void theOpeningIsAnnouncedOnceWithTheSignalsHeldWhileClosed() {
        MarketCalendar calendar = mock(MarketCalendar.class);
        when(calendar.sessions()).thenReturn(IB);
        Instant[] now = {ny(WED, 8, 0)};
        Clock clock = new Clock() {
            @Override
            public java.time.ZoneId getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(java.time.ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return now[0];
            }
        };
        SessionGate gate = new SessionGate(calendar, clock, published::add);

        gate.onTick(regular());
        gate.held();
        gate.held();
        now[0] = ny(WED, 9, 35);
        gate.onTick(regular());
        now[0] = ny(WED, 9, 36);
        gate.onTick(regular());

        assertEquals(
                List.of(new AutoTradeSessionOpenedEvent(
                        TradingSession.defaults().describe(), ny(WED, 15, 50), 2)),
                published);
        assertEquals(0, gate.status(regular()).heldSinceLastOpen());
    }

    @Test
    void startingInsideTheSessionAnnouncesNothing() {
        SessionGate gate = gate(ny(WED, 11, 0));

        gate.onTick(regular());

        assertTrue(published.isEmpty());
        assertTrue(gate.status(regular()).open());
    }

    @Test
    void customWindowsAndBuffersAreValidated() {
        assertThrows(IllegalArgumentException.class, () -> new TradingSession(Mode.CUSTOM, null, LocalTime.NOON, 0, 0)
                .validated());
        assertThrows(
                IllegalArgumentException.class,
                () -> new TradingSession(Mode.CUSTOM, LocalTime.of(3, 0), LocalTime.NOON, 0, 0).validated());
        assertThrows(
                IllegalArgumentException.class,
                () -> new TradingSession(Mode.CUSTOM, LocalTime.NOON, LocalTime.of(11, 0), 0, 0).validated());
        assertThrows(
                IllegalArgumentException.class, () -> new TradingSession(Mode.REGULAR, null, null, -1, 0).validated());
        assertEquals(
                Mode.REGULAR,
                new TradingSession(null, null, null, 5, 10).validated().mode());
    }

    @Test
    void withoutExecutionEngineTheCalendarFallsBackToWeekdays() {
        ExecutionEngineClient client = mock(ExecutionEngineClient.class);
        when(client.hours(any(), any())).thenThrow(new IllegalStateException("unreachable"));
        MarketCalendar calendar = new MarketCalendar(client, Clock.fixed(ny(WED, 12, 0), ZoneOffset.UTC));

        Sessions sessions = calendar.sessions();

        assertFalse(sessions.fromIb());
        assertTrue(sessions.regular().contains(day(WED, 9, 30, 16)));
        assertTrue(
                sessions.regular().stream()
                        .noneMatch(w -> w.start()
                                        .atZone(MarketCalendar.NEW_YORK)
                                        .getDayOfWeek()
                                        .getValue()
                                >= 6),
                "no weekend sessions");
    }

    @Test
    void theCalendarReadsIbsSessions() {
        ExecutionEngineClient client = mock(ExecutionEngineClient.class);
        when(client.hours(any(), any()))
                .thenReturn(new ExecutionEngineClient.MarketHours(
                        "SPY",
                        "US/Eastern",
                        List.of(new ExecutionEngineClient.Session("2026-12-30T14:30:00Z", "2026-12-30T21:00:00Z")),
                        List.of(new ExecutionEngineClient.Session("2026-12-30T09:00:00Z", "2026-12-31T01:00:00Z"))));
        MarketCalendar calendar = new MarketCalendar(client, Clock.fixed(ny(WED, 8, 0), ZoneOffset.UTC));

        Sessions sessions = calendar.sessions();

        assertTrue(sessions.fromIb());
        assertEquals(List.of(day(WED, 9, 30, 16)), sessions.regular());
    }
}
