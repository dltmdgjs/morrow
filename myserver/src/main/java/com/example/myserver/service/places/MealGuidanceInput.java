package com.example.myserver.service.places;

import java.math.BigDecimal;
import java.util.List;

/** Explicit AI allowlist. No account ID/date, identity, GPS, place facts, names, photos or reviews. */
public record MealGuidanceInput(Integer savedDailyCalorieGoal, Today today, Recent recent,
                               String weightGoalDirection, List<Evidence> evidence) {
    public record Today(boolean foodRecorded, int foodRecordCount, Long calories,
                        BigDecimal carbohydrate, BigDecimal protein, BigDecimal fat,
                        boolean exerciseRecorded, Long exerciseMinutes) {}
    public record Recent(int windowDays, int foodRecordedDays, BigDecimal averageCaloriesPerRecordedDay,
                         BigDecimal averageCarbohydratePerRecordedDay, BigDecimal averageProteinPerRecordedDay,
                         BigDecimal averageFatPerRecordedDay, int exerciseRecordedDays, long exerciseMinutes) {}
    public record Evidence(String id, String description) {}
}
