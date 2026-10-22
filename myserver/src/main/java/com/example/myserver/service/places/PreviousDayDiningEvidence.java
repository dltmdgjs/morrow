package com.example.myserver.service.places;

import com.example.myserver.dto.places.NearbyRecommendationsResponse.PreviousDayContext;
import java.math.BigDecimal;
import java.util.Objects;
import java.util.stream.Collectors;

/** Bounded own-record evidence shared by the two consented dining selectors. No dates or identity. */
final class PreviousDayDiningEvidence {
    private PreviousDayDiningEvidence() {}

    static String describe(PreviousDayContext day) {
        if (day == null || !day.foodRecorded() && !day.exerciseRecorded()) return null;
        StringBuilder result = new StringBuilder();
        if (day.foodRecorded()) {
            result.append("어제 식사 기록 ").append(day.foodRecordCount()).append("건: 열량 ")
                    .append(amount(day.calories(), " kcal")).append(" · 단백질 ").append(grams(day.protein())).append(". ");
            String names = day.foodRecords().stream().filter(Objects::nonNull).filter(row -> row.daysAgo() == 1)
                    .map(row -> name(row.foodName())).filter(value -> !value.isBlank()).limit(1).collect(Collectors.joining(" · "));
            if (!names.isEmpty()) result.append("살펴본 어제 음식: ").append(names).append(". ");
        }
        if (day.exerciseRecorded()) {
            result.append("어제 운동 기록 ").append(day.exerciseRecordCount()).append("건: 시간 ")
                    .append(amount(day.exerciseMinutes(), "분")).append(" · 기록된 예상 소모량 ")
                    .append(amount(day.caloriesBurned(), " kcal")).append(". ");
            String names = day.exerciseRecords().stream().filter(Objects::nonNull).filter(row -> row.daysAgo() == 1)
                    .filter(row -> row.durationMinutes() != null && row.durationMinutes() > 0 && !name(row.exerciseName()).isBlank())
                    .limit(1).map(row -> name(row.exerciseName()) + " " + row.durationMinutes() + "분 ("
                            + (row.caloriesBurned() != null && row.caloriesBurned() >= 0
                            ? "기록된 예상 소모량 " + row.caloriesBurned() + " kcal" : "소모 칼로리 미기록") + ")")
                    .collect(Collectors.joining(" · "));
            if (!names.isEmpty()) result.append("살펴본 어제 운동: ").append(names).append(". ");
        }
        String description = result.append("일부 기록일 수 있으며 오늘 기록과 합산하거나 부족분을 이월하지 않아요.").toString();
        // An invalid oversized optional fact must not turn ordinary nearby discovery into an error.
        return description.length() <= 500 ? description : null;
    }

    private static String amount(Long value, String unit) { return value == null || value < 0 ? "미확인" : value + unit; }
    private static String grams(BigDecimal value) { return value == null || value.signum() < 0 ? "미확인" : value.stripTrailingZeros().toPlainString() + " g"; }
    private static String name(String value) {
        String clean = value == null ? "" : value.replaceAll("[\\p{Cc}\\p{Cf}]", " ").replaceAll("\\s+", " ").strip();
        // The raw-evidence string is also consumed by older clients with a 500-character row cap.
        // Full 4+4 observations remain in recordContext; the evidence row samples one name per kind.
        return clean.codePointCount(0, clean.length()) <= 40 ? clean : clean.substring(0, clean.offsetByCodePoints(0, 39)) + "…";
    }
}
