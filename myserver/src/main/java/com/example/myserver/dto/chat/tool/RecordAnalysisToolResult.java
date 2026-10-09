package com.example.myserver.dto.chat.tool;

import com.example.myserver.dto.ai.AiHealthContext;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** Exact, member-bound recorded totals. Missing measurements are null, never inferred zero. */
public record RecordAnalysisToolResult(
        LocalDate startDate,
        LocalDate endDate,
        int totalDays,
        AiHealthContext.ProfileContext profile,
        List<Day> days,
        Totals totals) {
    public RecordAnalysisToolResult {
        days = List.copyOf(days);
    }

    public record Day(
            LocalDate date,
            long foodRecordCount,
            long exerciseRecordCount,
            Long consumedCalories,
            BigDecimal carbohydrate,
            BigDecimal protein,
            BigDecimal fat,
            Long exerciseMinutes,
            Long burnedCalories) {}

    public record Totals(
            long foodRecordCount,
            long exerciseRecordCount,
            Long consumedCalories,
            BigDecimal carbohydrate,
            BigDecimal protein,
            BigDecimal fat,
            Long exerciseMinutes,
            Long burnedCalories,
            int foodRecordedDays,
            int exerciseRecordedDays) {}
}
