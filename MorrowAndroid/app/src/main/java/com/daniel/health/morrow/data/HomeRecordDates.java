package com.daniel.health.morrow.data;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.Objects;

/** Date-only rules shared by the home week strip and its inclusive calendar request. */
public final class HomeRecordDates {
    private HomeRecordDates() {}

    public static boolean canSelect(LocalDate date, LocalDate today) {
        return date != null && today != null && !date.isAfter(today);
    }

    public static LocalDate weekStart(LocalDate selected) {
        return Objects.requireNonNull(selected, "selected")
                .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
    }

    /** Future cells remain visible, but no calendar flags are requested for future dates. */
    public static LocalDate weekEnd(LocalDate selected, LocalDate today) {
        if (!canSelect(selected, today)) throw new IllegalArgumentException("Record date cannot be in the future");
        LocalDate sunday = weekStart(selected).plusDays(6);
        return sunday.isAfter(today) ? today : sunday;
    }
}
