package com.daniel.health.morrow.data;

import java.time.DayOfWeek;
import java.time.LocalDate;
import org.junit.Test;
import static org.junit.Assert.*;

public final class HomeRecordDatesTest {
    @Test public void everyDayUsesTheSameMondayToSundayWeek() {
        LocalDate monday = LocalDate.of(2026, 10, 19);
        for (int offset = 0; offset < 7; offset++) {
            LocalDate selected = monday.plusDays(offset);
            assertEquals(monday, HomeRecordDates.weekStart(selected));
            assertEquals(monday.plusDays(6), HomeRecordDates.weekEnd(selected, monday.plusDays(14)));
        }
    }

    @Test public void weeksCrossMonthAndYearBoundariesWithoutChangingWeekdays() {
        assertEquals(LocalDate.of(2026, 9, 28), HomeRecordDates.weekStart(LocalDate.of(2026, 10, 1)));
        assertEquals(LocalDate.of(2020, 12, 28), HomeRecordDates.weekStart(LocalDate.of(2021, 1, 1)));
        assertEquals(LocalDate.of(2021, 1, 3), HomeRecordDates.weekEnd(LocalDate.of(2021, 1, 1), LocalDate.of(2021, 1, 10)));
        assertEquals(DayOfWeek.MONDAY, HomeRecordDates.weekStart(LocalDate.of(2024, 2, 29)).getDayOfWeek());
    }

    @Test public void currentWeekRequestsOnlyThroughToday() {
        LocalDate today = LocalDate.of(2026, 10, 24);
        assertEquals(today, HomeRecordDates.weekEnd(today, today));
        assertEquals(today, HomeRecordDates.weekEnd(today.minusDays(5), today));
        assertEquals(LocalDate.of(2026, 10, 18), HomeRecordDates.weekEnd(today.minusWeeks(1), today));
    }

    @Test public void absentAndFutureSelectionsAreRejectedButTodayAndHistoryAreAllowed() {
        LocalDate today = LocalDate.of(2026, 10, 24);
        assertFalse(HomeRecordDates.canSelect(null, today));
        assertFalse(HomeRecordDates.canSelect(today.plusDays(1), today));
        assertTrue(HomeRecordDates.canSelect(today, today));
        assertTrue(HomeRecordDates.canSelect(today.minusYears(1), today));
    }

    @Test(expected = IllegalArgumentException.class) public void calendarRangeCannotStartInTheFuture() {
        LocalDate today = LocalDate.of(2026, 10, 24);
        HomeRecordDates.weekEnd(today.plusDays(1), today);
    }
}
