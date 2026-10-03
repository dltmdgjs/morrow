package com.example.myserver.dto.chat.tool;

import java.time.LocalDate;
import java.util.List;

public record ExerciseRecordsToolResult(
        LocalDate startDate,
        LocalDate endDate,
        long recordCount,
        int returnedCount,
        boolean truncated,
        List<ExerciseFact> records) {

    public ExerciseRecordsToolResult {
        records = List.copyOf(records);
    }

    public record ExerciseFact(
            LocalDate date,
            String exerciseName,
            Integer durationMinutes,
            Integer caloriesBurned) {}
}
