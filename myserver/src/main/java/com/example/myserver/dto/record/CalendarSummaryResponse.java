package com.example.myserver.dto.record;

import java.time.LocalDate;
import java.util.List;

public record CalendarSummaryResponse(List<Day> days) {
    public CalendarSummaryResponse {
        days = List.copyOf(days);
    }

    public record Day(
            LocalDate date,
            boolean hasWeight,
            boolean hasFood,
            boolean hasExercise) {}
}
