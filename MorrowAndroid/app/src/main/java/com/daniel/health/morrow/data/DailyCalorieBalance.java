package com.daniel.health.morrow.data;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.math.BigDecimal;

/** Balance of the saved daily goal, recorded intake, and recorded exercise burn. */
public final class DailyCalorieBalance {
    private static final BigDecimal MAX_DAILY_TOTAL = BigDecimal.valueOf(Integer.MAX_VALUE);
    private static final int MAX_NUMBER_TEXT_LENGTH = 64;

    private DailyCalorieBalance() {}

    /** Null means unknown; real zero totals and a signed remaining balance are preserved. */
    public static final class Summary {
        public final BigDecimal goal, intake, exerciseBurned, remaining;
        public final boolean available;

        private Summary(BigDecimal goal, BigDecimal intake, BigDecimal exerciseBurned) {
            this.goal = goal;
            this.intake = intake;
            this.exerciseBurned = exerciseBurned;
            available = goal != null && intake != null && exerciseBurned != null;
            // Decimal arithmetic avoids overflow even when goal + burn exceeds Integer.MAX_VALUE.
            remaining = available ? goal.subtract(intake).add(exerciseBurned) : null;
        }
    }

    public static Summary calculate(JsonObject nutritionSummary, JsonObject exerciseSummary, JsonObject member) {
        return new Summary(DailyNutritionTargets.forMember(member).calories,
                dailyTotal(nutritionSummary, "totalCalories"),
                dailyTotal(exerciseSummary, "totalCaloriesBurned"));
    }

    private static BigDecimal dailyTotal(JsonObject summary, String key) {
        JsonElement element = summary == null ? null : summary.get(key);
        if (element == null || !element.isJsonPrimitive()) return null;
        JsonPrimitive primitive = element.getAsJsonPrimitive();
        if (!primitive.isNumber() && !primitive.isString()) return null;
        String text = primitive.getAsString();
        if (text.length() > MAX_NUMBER_TEXT_LENGTH) return null;
        try {
            BigDecimal value = new BigDecimal(text.trim());
            // The daily-record API returns nonnegative int totals. Bound exponent expansion
            // before comparison or arithmetic, while accepting equivalent integer forms.
            if (value.signum() < 0 || value.scale() < -10 || value.scale() > 18
                    || (long) value.precision() - value.scale() > 10
                    || value.compareTo(MAX_DAILY_TOTAL) > 0
                    || value.stripTrailingZeros().scale() > 0) return null;
            return value;
        } catch (NumberFormatException exception) {
            return null;
        }
    }
}
