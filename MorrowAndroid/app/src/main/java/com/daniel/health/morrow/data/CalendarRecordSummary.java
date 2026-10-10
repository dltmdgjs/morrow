package com.daniel.health.morrow.data;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.time.LocalDate;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/** Immutable, account-scoped presence flags from one complete inclusive calendar range. */
public final class CalendarRecordSummary {
    public static final class Day {
        public final boolean hasFood, hasExercise, hasWeight;

        private Day(boolean hasFood, boolean hasExercise, boolean hasWeight) {
            this.hasFood = hasFood;
            this.hasExercise = hasExercise;
            this.hasWeight = hasWeight;
        }
    }

    private static final Day EMPTY = new Day(false, false, false);
    public final LocalDate start, end;
    private final Map<LocalDate, Day> days;

    private CalendarRecordSummary(LocalDate start, LocalDate end, Map<LocalDate, Day> days) {
        this.start = start;
        this.end = end;
        this.days = Collections.unmodifiableMap(new LinkedHashMap<>(days));
    }

    /** A malformed reply is unknown, never an apparently empty range. */
    public static CalendarRecordSummary parse(LocalDate start, LocalDate end, JsonObject response) {
        Objects.requireNonNull(start, "start");
        Objects.requireNonNull(end, "end");
        if (end.isBefore(start)) throw new IllegalArgumentException("Calendar range must be ordered");
        if (response == null || !response.has("days") || !response.get("days").isJsonArray())
            throw new IllegalArgumentException("Calendar days are required");
        Map<LocalDate, Day> days = new LinkedHashMap<>();
        for (JsonElement element : response.getAsJsonArray("days")) {
            if (!element.isJsonObject()) throw new IllegalArgumentException("Calendar day must be an object");
            JsonObject row = element.getAsJsonObject();
            JsonElement dateValue = row.get("date");
            if (dateValue == null || !dateValue.isJsonPrimitive() || !dateValue.getAsJsonPrimitive().isString())
                throw new IllegalArgumentException("Calendar date is required");
            LocalDate date;
            try { date = LocalDate.parse(dateValue.getAsString()); }
            catch (RuntimeException invalid) { throw new IllegalArgumentException("Invalid calendar date", invalid); }
            if (date.isBefore(start) || date.isAfter(end) || days.containsKey(date))
                throw new IllegalArgumentException("Calendar dates must belong to the requested range and be unique");
            days.put(date, new Day(flag(row, "hasFood"), flag(row, "hasExercise"), flag(row, "hasWeight")));
        }
        return new CalendarRecordSummary(start, end, days);
    }

    private static boolean flag(JsonObject row, String key) {
        JsonElement value = row.get(key);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isBoolean())
            throw new IllegalArgumentException("Calendar presence flag is required");
        return value.getAsBoolean();
    }

    /** Missing dates in a successfully loaded range have no records; other dates are unknown. */
    public Day day(LocalDate date) {
        return date != null && !date.isBefore(start) && !date.isAfter(end) ? days.getOrDefault(date, EMPTY) : null;
    }

    public Map<LocalDate, Day> days() { return days; }
}
