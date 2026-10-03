package com.example.myserver.dto.member;

import java.math.BigDecimal;
import java.util.List;

public record GoalPreviewResponse(
        boolean eligible,
        String reasonCode,
        String message,
        Mode mode,
        Integer dailyCalorieGoal,
        BigDecimal dailyCarbohydrateGoalGrams,
        BigDecimal dailyProteinGoalGrams,
        BigDecimal dailyFatGoalGrams,
        Integer maintenanceCalories,
        Integer estimatedWeeksMin,
        Integer estimatedWeeksMax,
        PeriodStatus periodStatus,
        List<String> notes) {
    public enum Mode { LOSE, GAIN, MAINTAIN }
    public enum PeriodStatus { ESTIMATED, MAINTAIN, REVIEW_REQUIRED, NOT_ELIGIBLE }
}
