package com.daniel.health.morrow.data;

import java.time.LocalDate;
import org.junit.Test;
import static org.junit.Assert.*;

public final class RecordDateContextTest {
    private final LocalDate today = LocalDate.of(2026, 10, 24);

    @Test public void newRecordsUseTheDateSelectedOnHome() {
        assertEquals(today.minusDays(10), RecordDateContext.resolve("2026-10-14", null, today));
    }

    @Test public void existingRecordDateWinsOverAConflictingCallerDate() {
        assertEquals(today.minusDays(10), RecordDateContext.resolve(today.toString(), "2026-10-14", today));
    }

    @Test public void existingRecordDateDoesNotRequireALaunchDate() {
        assertEquals(today.minusDays(10), RecordDateContext.resolve(null, "2026-10-14", today));
        assertEquals(today.minusDays(10), RecordDateContext.resolve("invalid", "2026-10-14", today));
    }

    @Test public void missingAndInvalidNewDatesUseTheProvidedSeoulDay() {
        for (String date : new String[]{null, "", "invalid", "2026-02-30"})
            assertEquals(today, RecordDateContext.resolve(date, null, today));
    }

    @Test public void selectedDateRemainsTheSameEvenWhenTheFallbackDayChangesAtMidnight() {
        assertEquals(today, RecordDateContext.resolve(today.toString(), null, today.plusDays(1)));
    }

    @Test public void legacyRecordsWithoutADateKeepTheirPassedRecordDate() {
        assertEquals(today.minusDays(10), RecordDateContext.resolve("2026-10-14", "", today));
    }
}
