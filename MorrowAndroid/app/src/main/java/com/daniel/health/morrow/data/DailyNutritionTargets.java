package com.daniel.health.morrow.data;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.math.BigDecimal;
import java.math.RoundingMode;

/** Shared app-plan targets, not clinical recommendations or guessed defaults. */
public final class DailyNutritionTargets {
    private static final BigDecimal MAX_CALORIES = BigDecimal.valueOf(Integer.MAX_VALUE);
    private static final int MAX_NUMBER_TEXT_LENGTH = 64;
    private static final Targets UNAVAILABLE = new Targets(null, null, null, null);

    private DailyNutritionTargets() {}

    public static final class Targets {
        public final BigDecimal calories, carbohydrate, protein, fat;
        public final boolean available;

        private Targets(BigDecimal calories, BigDecimal carbohydrate, BigDecimal protein, BigDecimal fat) {
            this.calories = calories;
            this.carbohydrate = carbohydrate;
            this.protein = protein;
            this.fat = fat;
            available = calories != null;
        }
    }

    public static Targets forMember(JsonObject member) {
        JsonElement completed = member == null ? null : member.get("profileCompleted");
        if (completed == null || !completed.isJsonPrimitive()
                || !completed.getAsJsonPrimitive().isBoolean() || !completed.getAsBoolean()) return UNAVAILABLE;
        BigDecimal calories = calorieGoal(member);
        if (calories == null) return UNAVAILABLE;
        // Same 50/20/30 allocation and one-decimal HALF_UP rounding as GoalPlanningService.
        return new Targets(calories,
                calories.multiply(new BigDecimal("0.50")).divide(new BigDecimal("4"), 1, RoundingMode.HALF_UP),
                calories.multiply(new BigDecimal("0.20")).divide(new BigDecimal("4"), 1, RoundingMode.HALF_UP),
                calories.multiply(new BigDecimal("0.30")).divide(new BigDecimal("9"), 1, RoundingMode.HALF_UP));
    }

    private static BigDecimal calorieGoal(JsonObject member) {
        JsonElement element = member.get("dailyCalorieGoal");
        if (element == null || !element.isJsonPrimitive()) return null;
        JsonPrimitive primitive = element.getAsJsonPrimitive();
        if (!primitive.isNumber() && !primitive.isString()) return null;
        String text = primitive.getAsString();
        if (text.length() > MAX_NUMBER_TEXT_LENGTH) return null;
        try {
            BigDecimal value = new BigDecimal(text.trim());
            // Preserve the portion preview's existing accepted goal range and decimal rules.
            // Check exponent bounds before comparisons, formatting, or arithmetic.
            if (value.signum() <= 0 || value.scale() > 2 || value.scale() < -10
                    || (long) value.precision() - value.scale() > 10
                    || value.compareTo(MAX_CALORIES) > 0) return null;
            return value;
        } catch (NumberFormatException exception) {
            return null;
        }
    }
}
