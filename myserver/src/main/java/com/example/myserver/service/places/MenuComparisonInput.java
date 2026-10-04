package com.example.myserver.service.places;

import java.math.BigDecimal;
import java.util.List;

/** Explicit allowlist. No identity, date, weight, exercise, location, Google fields, URLs or catalog refs. */
public record MenuComparisonInput(Integer savedDailyCalorieGoal, RecordSummary today, RecentSummary recent,
        List<Menu> menus, List<Evidence> evidence) {
    public record RecordSummary(boolean foodRecorded, int recordCount, Long calories,
            BigDecimal carbohydrate, BigDecimal protein, BigDecimal fat) {}
    public record RecentSummary(int windowDays, int foodRecordedDays, BigDecimal caloriesPerRecordedDay,
            BigDecimal carbohydratePerRecordedDay, BigDecimal proteinPerRecordedDay, BigDecimal fatPerRecordedDay) {}
    /** officialName keeps wire compatibility; provenance is in evidence and may be user-confirmed only. */
    public record Menu(String optionId, String officialName, String portion, BigDecimal calories,
            BigDecimal carbohydrate, BigDecimal protein, BigDecimal fat, String comparisonMode) {}
    public record Evidence(String id, String optionId, String text) {}
}
