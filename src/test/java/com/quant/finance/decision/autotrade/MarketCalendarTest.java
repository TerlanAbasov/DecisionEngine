package com.quant.finance.decision.autotrade;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.quant.finance.decision.client.ExecutionEngineClient;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class MarketCalendarTest {

    private static final Instant WED_NOON = ny("2026-12-30T12:00");

    private final ExecutionEngineClient client = mock(ExecutionEngineClient.class);
    private final List<Runnable> queued = new ArrayList<>();

    private static Instant ny(String dateTime) {
        return LocalDateTime.parse(dateTime).atZone(MarketCalendar.NEW_YORK).toInstant();
    }

    private static ExecutionEngineClient.Session session(String start, String end) {
        return new ExecutionEngineClient.Session(ny(start).toString(), ny(end).toString());
    }

    /** IB's calendar: Wed 30 Dec, Thu 31 Dec closing 13:00, New Year's Day closed, Mon 4 Jan. */
    private static ExecutionEngineClient.MarketHours hours() {
        return new ExecutionEngineClient.MarketHours(
                "SPY",
                "US/Eastern",
                List.of(
                        session("2026-12-30T09:30", "2026-12-30T16:00"),
                        session("2026-12-31T09:30", "2026-12-31T13:00"),
                        session("2027-01-04T09:30", "2027-01-04T16:00")),
                List.of());
    }

    private MarketCalendar calendar() {
        MarketCalendar calendar = new MarketCalendar(client, Clock.fixed(WED_NOON, ZoneOffset.UTC));
        calendar.background = queued::add;
        return calendar;
    }

    @Test
    void itNeverWaitsForExecutionEngineAndAnswersWithWeekdaysMeanwhile() {
        when(client.hours(any(), any())).thenReturn(hours());
        MarketCalendar calendar = calendar();

        assertThat(calendar.regularOpen(ny("2027-01-01T10:00"))).isTrue(); // holiday not known yet
        assertThat(calendar.regularOpen(ny("2027-01-02T10:00"))).isFalse(); // Saturday
        verify(client, never()).hours(any(), any()); // only queued
        assertThat(queued).hasSize(1); // one refresh however often it is asked
    }

    @Test
    void withIbsCalendarHolidaysAndEarlyClosesAreClosed() {
        when(client.hours(any(), any())).thenReturn(hours());
        MarketCalendar calendar = calendar();
        calendar.regularOpen(WED_NOON);
        queued.remove(0).run();

        assertThat(calendar.regularOpen(ny("2026-12-30T15:59"))).isTrue();
        assertThat(calendar.regularOpen(ny("2026-12-31T12:59"))).isTrue();
        assertThat(calendar.regularOpen(ny("2026-12-31T13:30"))).isFalse();
        assertThat(calendar.regularOpen(ny("2027-01-01T09:30"))).isFalse(); // New Year's Day
        assertThat(calendar.regularOpen(ny("2027-01-04T09:30"))).isTrue();
        assertThat(queued).isEmpty();
        verify(client, times(1)).hours(any(), any());
    }

    @Test
    void whenExecutionEngineCantAnswerTheWeekdaysStandInIsKeptForAWhile() {
        when(client.hours(any(), any())).thenThrow(new IllegalStateException("unreachable"));
        MarketCalendar calendar = calendar();
        calendar.regularOpen(WED_NOON);
        queued.remove(0).run();

        assertThat(calendar.regularOpen(ny("2027-01-01T10:00"))).isTrue();
        assertThat(queued).isEmpty(); // asked again only after RETRY
    }
}
