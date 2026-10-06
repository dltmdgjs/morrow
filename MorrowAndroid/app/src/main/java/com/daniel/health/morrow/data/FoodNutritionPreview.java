package com.daniel.health.morrow.data;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Map;

/** Pure portion preview. Goals are the app's daily plan targets, not clinical recommendations. */
public final class FoodNutritionPreview {
    private static final BigDecimal MAX_INTEGER = BigDecimal.valueOf(Integer.MAX_VALUE);
    private static final BigDecimal HUNDRED = new BigDecimal("100");
    private static final int MAX_NUMBER_TEXT_LENGTH = 64;

    private FoodNutritionPreview() {}

    public enum Source { CATALOG, SAVED_RECORD, MANUAL, NONE }

    /** Null means unavailable; an actual zero nutrient is always retained as zero. */
    public static final class Preview {
        public final BigDecimal calories, carbohydrate, protein, fat;
        public final BigDecimal calorieGoal, carbohydrateGoal, proteinGoal, fatGoal;
        public final boolean hasGoals, quantityValid;
        public final Source source;

        private Preview(BigDecimal[] nutrients, BigDecimal[] goals, boolean quantityValid, Source source) {
            calories = nutrients[0]; carbohydrate = nutrients[1]; protein = nutrients[2]; fat = nutrients[3];
            calorieGoal = goals[0]; carbohydrateGoal = goals[1]; proteinGoal = goals[2]; fatGoal = goals[3];
            hasGoals = calorieGoal != null;
            this.quantityValid = quantityValid;
            this.source = source;
        }
    }

    public static Preview calculate(boolean manual, JsonObject catalog, JsonObject originalRecord,
                                    boolean originalSnapshot, Map<String, String> values, JsonObject member) {
        BigDecimal amount = inputDecimal(values, "amount", true, 6);
        BigDecimal[] nutrients = new BigDecimal[4];
        BigDecimal[] goals = goals(member);
        Source source = manual ? Source.MANUAL : originalSnapshot ? Source.SAVED_RECORD
                : catalog != null ? Source.CATALOG : Source.NONE;
        if (amount != null) {
            if (source == Source.MANUAL) {
                // Manual fields already describe the whole entered portion. Never rescale them.
                nutrients[0] = inputCalories(values);
                nutrients[1] = inputDecimal(values, "carbohydrate", false, 6);
                nutrients[2] = inputDecimal(values, "protein", false, 6);
                nutrients[3] = inputDecimal(values, "fat", false, 6);
            } else if (source == Source.SAVED_RECORD) {
                BigDecimal originalAmount = jsonDecimal(originalRecord, "amount", true, 6);
                if (originalAmount != null) {
                    BigDecimal[] original = {
                            jsonCalories(originalRecord),
                            jsonDecimal(originalRecord, "carbohydrate", false, 6),
                            jsonDecimal(originalRecord, "protein", false, 6),
                            jsonDecimal(originalRecord, "fat", false, 6)
                    };
                    for (int i = 0; i < nutrients.length; i++) {
                        // Equal-quantity edits keep the saved snapshot exactly, even when partially missing.
                        nutrients[i] = amount.compareTo(originalAmount) == 0 ? original[i]
                                : scale(original[i], amount, originalAmount, i == 0 ? 0 : 2);
                        if(i == 0) nutrients[i] = storableCalories(nutrients[i]);
                    }
                }
            } else if (source == Source.CATALOG) {
                BigDecimal base = jsonDecimal(catalog, "baseAmount", true, 8);
                if (base != null) {
                    String[] keys = {"calories", "carbohydrate", "protein", "fat"};
                    for (int i = 0; i < keys.length; i++) {
                        // The server calculates two decimal places, then persists calories as an integer.
                        BigDecimal value = scale(jsonDecimal(catalog, keys[i], false, 8), amount, base, 2);
                        nutrients[i] = i == 0 && value != null
                                ? storableCalories(value.setScale(0, RoundingMode.HALF_UP)) : value;
                    }
                }
            }
        }
        return new Preview(nutrients, goals, amount != null, source);
    }

    /** Actual percentage, including values above 100%; the UI may cap only the filled bar. */
    public static BigDecimal percentage(BigDecimal amount, BigDecimal goal) {
        if (!boundedForRatio(amount) || !boundedForRatio(goal) || amount.signum() < 0 || goal.signum() <= 0) return null;
        return amount.multiply(HUNDRED).divide(goal, 1, RoundingMode.HALF_UP);
    }

    private static BigDecimal[] goals(JsonObject member) {
        BigDecimal[] result = new BigDecimal[4];
        JsonElement completed = member == null ? null : member.get("profileCompleted");
        if (completed == null || !completed.isJsonPrimitive()
                || !completed.getAsJsonPrimitive().isBoolean() || !completed.getAsBoolean()) return result;
        BigDecimal calories = jsonDecimal(member, "dailyCalorieGoal", true, 10);
        if (calories == null || calories.compareTo(MAX_INTEGER) > 0) return result;
        result[0] = calories;
        // Same 50/20/30 allocation and rounding as GoalPlanningService; no default or daily accumulation.
        result[1] = calories.multiply(new BigDecimal("0.50")).divide(new BigDecimal("4"), 1, RoundingMode.HALF_UP);
        result[2] = calories.multiply(new BigDecimal("0.20")).divide(new BigDecimal("4"), 1, RoundingMode.HALF_UP);
        result[3] = calories.multiply(new BigDecimal("0.30")).divide(new BigDecimal("9"), 1, RoundingMode.HALF_UP);
        return result;
    }

    private static BigDecimal scale(BigDecimal nutrient, BigDecimal amount, BigDecimal basis, int scale) {
        return nutrient == null ? null : nutrient.multiply(amount).divide(basis, scale, RoundingMode.HALF_UP);
    }

    private static BigDecimal storableCalories(BigDecimal calories) {
        return calories != null && calories.compareTo(MAX_INTEGER) <= 0 ? calories : null;
    }

    private static BigDecimal inputDecimal(Map<String, String> values, String key, boolean positive, int digits) {
        return decimal(values == null ? null : values.get(key), positive, digits);
    }

    private static BigDecimal inputCalories(Map<String, String> values) {
        String text = values == null ? null : values.get("calories");
        if (text == null || text.length() > MAX_NUMBER_TEXT_LENGTH) return null;
        try {
            int value = Integer.parseInt(text.trim());
            return value < 0 ? null : BigDecimal.valueOf(value);
        } catch (NumberFormatException exception) {
            return null;
        }
    }

    private static BigDecimal jsonCalories(JsonObject object) {
        BigDecimal value = jsonDecimal(object, "calories", false, 10);
        return value != null && value.stripTrailingZeros().scale() <= 0 && value.compareTo(MAX_INTEGER) <= 0 ? value : null;
    }

    private static BigDecimal jsonDecimal(JsonObject object, String key, boolean positive, int digits) {
        JsonElement element = object == null ? null : object.get(key);
        if (element == null || !element.isJsonPrimitive()) return null;
        JsonPrimitive primitive = element.getAsJsonPrimitive();
        if (!primitive.isNumber() && !primitive.isString()) return null;
        return decimal(primitive.getAsString(), positive, digits);
    }

    private static BigDecimal decimal(String text, boolean positive, int digits) {
        if (text == null || text.length() > MAX_NUMBER_TEXT_LENGTH) return null;
        try {
            BigDecimal value = new BigDecimal(text.trim());
            // Check scale before any plain-string rendering. Use long arithmetic for hostile exponents.
            if (value.signum() < (positive ? 1 : 0) || value.scale() > 2 || value.scale() < -digits
                    || (long) value.precision() - value.scale() > digits) return null;
            return value;
        } catch (NumberFormatException exception) {
            return null;
        }
    }

    private static boolean boundedForRatio(BigDecimal value) {
        return value != null && value.precision() <= 36 && value.scale() >= -18 && value.scale() <= 18
                && (long) value.precision() - value.scale() <= 18;
    }
}
