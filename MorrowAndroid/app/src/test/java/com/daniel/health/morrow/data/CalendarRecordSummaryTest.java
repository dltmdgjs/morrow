package com.daniel.health.morrow.data;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.time.LocalDate;
import org.junit.Test;
import static org.junit.Assert.*;

public final class CalendarRecordSummaryTest {
    private static final LocalDate START = LocalDate.of(2026, 10, 1);
    private static final LocalDate END = LocalDate.of(2026, 10, 31);

    @Test public void flagsKeepEveryIndependentCombinationIncludingWeightOnly() {
        JsonArray days = new JsonArray();
        for (int flags = 0; flags < 8; flags++)
            days.add(day(START.plusDays(flags), (flags & 1) != 0, (flags & 2) != 0, (flags & 4) != 0));
        JsonObject response = new JsonObject(); response.add("days", days);
        CalendarRecordSummary summary = CalendarRecordSummary.parse(START, END, response);
        for (int flags = 0; flags < 8; flags++) {
            CalendarRecordSummary.Day row = summary.day(START.plusDays(flags));
            assertEquals((flags & 1) != 0, row.hasFood);
            assertEquals((flags & 2) != 0, row.hasExercise);
            assertEquals((flags & 4) != 0, row.hasWeight);
        }
    }

    @Test public void successfullyLoadedMissingDatesAreEmptyButOtherDatesRemainUnknown() {
        CalendarRecordSummary summary = CalendarRecordSummary.parse(START, END, json("{\"days\":[]}"));
        assertFalse(summary.day(START).hasFood);
        assertFalse(summary.day(START).hasExercise);
        assertFalse(summary.day(END).hasWeight);
        assertNull(summary.day(START.minusDays(1)));
        assertNull(summary.day(END.plusDays(1)));
        assertNull(summary.day(null));
    }

    @Test public void aRecentWeekCanCrossMonthAndYearBoundaries() {
        LocalDate start = LocalDate.of(2026, 12, 28), end = LocalDate.of(2027, 1, 3);
        CalendarRecordSummary summary = CalendarRecordSummary.parse(start, end, json(
                "{\"days\":[{\"date\":\"2026-12-31\",\"hasFood\":true,\"hasExercise\":false,\"hasWeight\":false},"
                + "{\"date\":\"2027-01-01\",\"hasFood\":false,\"hasExercise\":true,\"hasWeight\":true}]}"));
        assertEquals(start, summary.start); assertEquals(end, summary.end);
        assertTrue(summary.day(LocalDate.of(2026, 12, 31)).hasFood);
        assertTrue(summary.day(LocalDate.of(2027, 1, 1)).hasExercise);
        assertTrue(summary.day(LocalDate.of(2027, 1, 1)).hasWeight);
    }

    @Test public void responseAndMapCannotMutateTheKnownFlags() {
        JsonObject response = json("{\"days\":[{\"date\":\"2026-10-01\",\"hasFood\":true,\"hasExercise\":false,\"hasWeight\":false}]}");
        CalendarRecordSummary summary = CalendarRecordSummary.parse(START, END, response);
        response.getAsJsonArray("days").get(0).getAsJsonObject().addProperty("hasFood", false);
        assertTrue(summary.day(START).hasFood);
        assertThrows(UnsupportedOperationException.class, () -> summary.days().clear());
    }

    @Test public void missingNullAndMalformedDaysDoNotBecomeEmptyMonths() {
        for (String body : new String[]{"{}", "{\"days\":null}", "{\"days\":{}}", "{\"days\":[null]}", "{\"days\":[false]}"})
            assertThrows(body, IllegalArgumentException.class, () -> CalendarRecordSummary.parse(START, END, json(body)));
        assertThrows(IllegalArgumentException.class, () -> CalendarRecordSummary.parse(START, END, null));
    }

    @Test public void absentOrStringFlagsDoNotPretendRecordsAreAbsent() {
        for (String body : new String[]{
                "{\"days\":[{\"date\":\"2026-10-01\",\"hasFood\":true,\"hasExercise\":false}]}",
                "{\"days\":[{\"date\":\"2026-10-01\",\"hasFood\":\"true\",\"hasExercise\":false,\"hasWeight\":false}]}",
                "{\"days\":[{\"date\":\"2026-10-01\",\"hasFood\":false,\"hasExercise\":null,\"hasWeight\":false}]}",
                "{\"days\":[{\"date\":\"2026-10-01\",\"hasFood\":false,\"hasExercise\":false,\"hasWeight\":1}]}"})
            assertThrows(body, IllegalArgumentException.class, () -> CalendarRecordSummary.parse(START, END, json(body)));
    }

    @Test public void invalidOutOfRangeAndDuplicateDatesRejectTheWholeReply() {
        for (String date : new String[]{"2026-10-32", "2026-09-30", "2026-11-01", "2026-10-01T00:00:00"}) {
            JsonObject response = new JsonObject(); JsonArray days = new JsonArray();
            JsonObject row = day(START, true, true, true); row.addProperty("date", date); days.add(row); response.add("days", days);
            assertThrows(date, IllegalArgumentException.class, () -> CalendarRecordSummary.parse(START, END, response));
        }
        JsonObject response = new JsonObject(); JsonArray days = new JsonArray();
        days.add(day(START, true, false, false)); days.add(day(START, false, false, true)); response.add("days", days);
        assertThrows(IllegalArgumentException.class, () -> CalendarRecordSummary.parse(START, END, response));
    }

    @Test public void reversedRangesAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> CalendarRecordSummary.parse(END, START, json("{\"days\":[]}")));
    }

    private static JsonObject day(LocalDate date, boolean food, boolean exercise, boolean weight) {
        JsonObject row = new JsonObject(); row.addProperty("date", date.toString()); row.addProperty("hasFood", food);
        row.addProperty("hasExercise", exercise); row.addProperty("hasWeight", weight); return row;
    }
    private static JsonObject json(String value) { return JsonParser.parseString(value).getAsJsonObject(); }
}
