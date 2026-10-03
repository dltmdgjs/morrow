package com.example.myserver.dto.chat.tool;

import com.example.myserver.dto.health.HealthSummaryResponse;

public record HealthSummaryToolResult(
        HealthSummaryResponse.Period period,
        HealthSummaryResponse.WeightSummary weight,
        HealthSummaryResponse.NutritionSummary nutrition,
        HealthSummaryResponse.ExerciseSummary exercise,
        HealthSummaryResponse.RecordSummary recordSummary) {}
