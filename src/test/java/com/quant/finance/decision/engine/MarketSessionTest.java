package com.quant.finance.decision.engine;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class MarketSessionTest {

    private static Instant ny(LocalDate day, int hour, int minute) {
        return LocalDateTime.of(day, LocalTime.of(hour, minute))
                .atZone(MarketSession.NEW_YORK)
                .toInstant();
    }

    /** One-minute bars on {@code day} from {@code from} up to, not including, {@code to} (New York time). */
    private static List<Instant> minutes(LocalDate day, LocalTime from, LocalTime to) {
        List<Instant> out = new ArrayList<>();
        for (LocalTime time = from; time.isBefore(to); time = time.plusMinutes(1)) {
            out.add(LocalDateTime.of(day, time).atZone(MarketSession.NEW_YORK).toInstant());
        }
        return out;
    }

    private static int indexOf(Instant[] dates, Instant instant) {
        for (int i = 0; i < dates.length; i++) {
            if (dates[i].equals(instant)) {
                return i;
            }
        }
        throw new AssertionError("no bar at " + instant);
    }

    @Test
    void regularHoursFollowNewYorkTimeInWinterAndSummer() {
        LocalDate winter = LocalDate.of(2026, 1, 15); // EST, UTC-5
        LocalDate summer = LocalDate.of(2026, 7, 15); // EDT, UTC-4
        for (LocalDate day : List.of(winter, summer)) {
            assertFalse(MarketSession.isRegular(ny(day, 9, 29)));
            assertTrue(MarketSession.isRegular(ny(day, 9, 30)));
            assertTrue(MarketSession.isRegular(ny(day, 15, 59)));
            assertFalse(MarketSession.isRegular(ny(day, 16, 0)));
            assertEquals(day, MarketSession.tradingDay(ny(day, 19, 0)), "evening bars belong to the same New York day");
            assertEquals(5, MarketSession.minutesSinceOpen(ny(day, 9, 35)));
        }
        assertEquals(Instant.parse("2026-01-15T14:30:00Z"), ny(winter, 9, 30));
        assertEquals(Instant.parse("2026-07-15T13:30:00Z"), ny(summer, 9, 30));
    }

    @Test
    void weekendsAreNeverRegular() {
        assertFalse(MarketSession.isRegular(ny(LocalDate.of(2026, 12, 12), 10, 0))); // Saturday
        assertFalse(MarketSession.isRegular(ny(LocalDate.of(2026, 12, 13), 10, 0))); // Sunday
        assertTrue(MarketSession.isRegular(ny(LocalDate.of(2026, 12, 14), 10, 0))); // Monday
    }

    @Test
    void onlyRegularBarsAfterTheFirstAndBeforeTheFlatWindowAreTradable() {
        LocalDate day = LocalDate.of(2026, 3, 10);
        List<Instant> bars = minutes(day, LocalTime.of(9, 0), LocalTime.of(17, 0)); // premarket and after hours too
        Instant[] dates = bars.toArray(new Instant[0]);
        boolean[] tradable = MarketSession.tradableMask(dates, 5);

        assertFalse(tradable[indexOf(dates, ny(day, 9, 29))], "premarket");
        assertFalse(
                tradable[indexOf(dates, ny(day, 9, 30))], "first regular bar: its entry would be a premarket price");
        assertTrue(tradable[indexOf(dates, ny(day, 9, 31))]);
        assertTrue(tradable[indexOf(dates, ny(day, 15, 54))], "last bar held: exits at its close, 15:55");
        assertFalse(tradable[indexOf(dates, ny(day, 15, 55))], "inside the last 5 minutes");
        assertFalse(tradable[indexOf(dates, ny(day, 16, 0))], "after hours");
    }

    @Test
    void nothingIsCarriedFromOneDayIntoTheNext() {
        LocalDate first = LocalDate.of(2026, 3, 10);
        LocalDate second = LocalDate.of(2026, 3, 11);
        List<Instant> bars = new ArrayList<>(minutes(first, LocalTime.of(9, 30), LocalTime.of(16, 0)));
        bars.addAll(minutes(second, LocalTime.of(9, 30), LocalTime.of(16, 0))); // regular hours only, no premarket
        Instant[] dates = bars.toArray(new Instant[0]);
        boolean[] tradable = MarketSession.tradableMask(dates, 0);

        assertTrue(tradable[indexOf(dates, ny(first, 15, 59))], "with no flat window the last bar may be held");
        assertFalse(tradable[indexOf(dates, ny(second, 9, 30))], "would earn the overnight gap");
        assertTrue(tradable[indexOf(dates, ny(second, 9, 31))]);
    }

    @Test
    void aHalfDayClosesWhereItsDataEnds() {
        LocalDate dayAfterThanksgiving = LocalDate.of(2026, 11, 27); // closes at 13:00
        Instant[] dates = minutes(dayAfterThanksgiving, LocalTime.of(9, 30), LocalTime.of(13, 0))
                .toArray(new Instant[0]);
        boolean[] tradable = MarketSession.tradableMask(dates, 5);

        assertTrue(tradable[indexOf(dates, ny(dayAfterThanksgiving, 12, 54))]);
        assertFalse(tradable[indexOf(dates, ny(dayAfterThanksgiving, 12, 55))]);
    }

    @Test
    void theFlatWindowWorksOnResampledBars() {
        LocalDate day = LocalDate.of(2026, 3, 10);
        List<Instant> bars = new ArrayList<>();
        for (LocalTime time = LocalTime.of(9, 30); time.isBefore(LocalTime.of(16, 0)); time = time.plusMinutes(5)) {
            bars.add(LocalDateTime.of(day, time).atZone(MarketSession.NEW_YORK).toInstant());
        }
        Instant[] dates = bars.toArray(new Instant[0]);
        boolean[] tradable = MarketSession.tradableMask(dates, 5);

        assertTrue(tradable[indexOf(dates, ny(day, 15, 50))], "the 15:50 bar ends at 15:55");
        assertFalse(tradable[indexOf(dates, ny(day, 15, 55))]);
    }

    @Test
    void restrictZeroesPositionsOutsideTheMask() {
        double[] position = {1, -1, 0.5, 1};
        MarketSession.restrict(position, new boolean[] {false, true, false, true});
        assertArrayEquals(new double[] {0, -1, 0, 1}, position);
    }
}
