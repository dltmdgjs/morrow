package com.daniel.health.morrow.data;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.math.BigDecimal;

/** Reads already-aggregated daily totals without rescaling portions or filling missing values. */
public final class DailyMacroIntake {
    private static final int MAX_NUMBER_TEXT_LENGTH = 64;

    private DailyMacroIntake() {}

    /** Null means unavailable; an actual zero nutrient is retained as zero. */
    public static final class Summary {
        public final BigDecimal carbohydrate, protein, fat;
        public final DailyNutritionTargets.Targets targets;

        private Summary(BigDecimal carbohydrate, BigDecimal protein, BigDecimal fat,
                        DailyNutritionTargets.Targets targets) {
            this.carbohydrate = carbohydrate;
            this.protein = protein;
            this.fat = fat;
            this.targets = targets;
        }
    }

    public static Summary calculate(JsonObject nutritionSummary, JsonObject member) {
        return new Summary(total(nutritionSummary, "carbohydrate"), total(nutritionSummary, "protein"),
                total(nutritionSummary, "fat"), DailyNutritionTargets.forMember(member));
    }

    private static BigDecimal total(JsonObject nutritionSummary, String key) {
        JsonElement element = nutritionSummary == null ? null : nutritionSummary.get(key);
        if (element == null || !element.isJsonPrimitive()) return null;
        JsonPrimitive primitive = element.getAsJsonPrimitive();
        if (!primitive.isNumber() && !primitive.isString()) return null;
        String text = primitive.getAsString();
        if (text.length() > MAX_NUMBER_TEXT_LENGTH) return null;
        try {
            BigDecimal value = new BigDecimal(text.trim());
            // Daily sums may exceed the six-digit per-food storage limit. These bounds only
            // prevent hostile decimal/exponent expansion and match the safe percentage range.
            if (value.signum() < 0 || value.precision() > 36 || value.scale() < -18 || value.scale() > 18
                    || (long) value.precision() - value.scale() > 18) return null;
            return value;
        } catch (NumberFormatException exception) {
            return null;
        }
    }
}
