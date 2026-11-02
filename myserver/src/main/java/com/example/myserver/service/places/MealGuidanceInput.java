package com.example.myserver.service.places;

import java.math.BigDecimal;
import java.util.List;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.example.myserver.dto.places.NearbyRecommendationsResponse.DiningRecordContext;

/** Explicit AI allowlist. v2 adds owned food/exercise names with separate consent; never account
 * ID/actual dates, personal identity, GPS, place facts, restaurant names, photos or reviews. */
public record MealGuidanceInput(Integer savedDailyCalorieGoal, Today today, Recent recent,
                               String weightGoalDirection, List<Evidence> evidence,
                               @JsonInclude(JsonInclude.Include.NON_NULL) DiningRecordContext recordContext) {
    public MealGuidanceInput(Integer savedDailyCalorieGoal, Today today, Recent recent,
            String weightGoalDirection, List<Evidence> evidence) {
        this(savedDailyCalorieGoal, today, recent, weightGoalDirection, evidence, null);
    }
    public record Today(boolean foodRecorded, int foodRecordCount, Long calories,
                        BigDecimal carbohydrate, BigDecimal protein, BigDecimal fat,
                        boolean exerciseRecorded, Long exerciseMinutes) {}
    public record Recent(int windowDays, int foodRecordedDays, BigDecimal averageCaloriesPerRecordedDay,
                         BigDecimal averageCarbohydratePerRecordedDay, BigDecimal averageProteinPerRecordedDay,
                         BigDecimal averageFatPerRecordedDay, int exerciseRecordedDays, long exerciseMinutes) {}
    public record Evidence(String id, String description) {}
}
