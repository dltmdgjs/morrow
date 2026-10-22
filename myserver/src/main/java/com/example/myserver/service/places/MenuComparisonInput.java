package com.example.myserver.service.places;

import java.math.BigDecimal;
import java.util.List;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.example.myserver.dto.places.NearbyRecommendationsResponse.DiningRecordContext;

/** Explicit allowlist. v2 adds consented owned observations; no identity, actual dates, raw weight,
 * location, Google fields, URLs or catalog refs. Legacy manual comparisons omit both optional fields. */
public record MenuComparisonInput(Integer savedDailyCalorieGoal, RecordSummary today, RecentSummary recent,
        List<Menu> menus, List<Evidence> evidence,
        @JsonInclude(JsonInclude.Include.NON_NULL) DiningRecordContext recordContext,
        @JsonInclude(JsonInclude.Include.NON_NULL) String weightGoalDirection,
        @JsonInclude(JsonInclude.Include.NON_NULL) List<RationaleChoice> rationaleChoices) {
    public MenuComparisonInput(Integer savedDailyCalorieGoal, RecordSummary today, RecentSummary recent,
            List<Menu> menus, List<Evidence> evidence) {
        this(savedDailyCalorieGoal, today, recent, menus, evidence, null, null, null);
    }
    public MenuComparisonInput(Integer savedDailyCalorieGoal, RecordSummary today, RecentSummary recent,
            List<Menu> menus, List<Evidence> evidence, DiningRecordContext recordContext, String weightGoalDirection) {
        this(savedDailyCalorieGoal, today, recent, menus, evidence, recordContext, weightGoalDirection, null);
    }
    public record RecordSummary(boolean foodRecorded, int recordCount, Long calories,
            BigDecimal carbohydrate, BigDecimal protein, BigDecimal fat) {}
    public record RecentSummary(int windowDays, int foodRecordedDays, BigDecimal caloriesPerRecordedDay,
            BigDecimal carbohydratePerRecordedDay, BigDecimal proteinPerRecordedDay, BigDecimal fatPerRecordedDay) {}
    public record Menu(String optionId, String officialName, String portion, BigDecimal calories,
            BigDecimal carbohydrate, BigDecimal protein, BigDecimal fat, String comparisonMode, String menuScope) {
        public Menu(String optionId, String officialName, String portion, BigDecimal calories,
                BigDecimal carbohydrate, BigDecimal protein, BigDecimal fat, String comparisonMode) {
            this(optionId, officialName, portion, calories, carbohydrate, protein, fat, comparisonMode, "BRANCH_REVIEWED");
        }
    }
    public record Evidence(String id, String optionId, String text) {}
    /** Closed server-owned relationships, not permission for model-authored prose or values. */
    public record RationaleChoice(String rationaleId, String optionId, String type,
            List<String> requiredEvidenceIds, @JsonInclude(JsonInclude.Include.NON_NULL) String peerOptionId) {}
}
