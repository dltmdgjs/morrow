package com.daniel.health.morrow.data;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Display-only grouping of saved meal records. It never changes or merges stored records. */
public final class MealRecordGroups {
    private static final String[] TYPES = {"BREAKFAST", "LUNCH", "DINNER", "SNACK", "UNKNOWN"};
    private static final String[] LABELS = {"아침", "점심", "저녁", "간식", "미분류"};
    private static final int MAX_NUMBER_TEXT_LENGTH = 64;

    private MealRecordGroups() {}

    public static final class Group {
        public final String mealType;
        public final String label;
        public final List<JsonObject> records;
        /** Null means at least one saved value is unavailable or the sum cannot be represented. */
        public final Long totalCalories;

        private Group(int index, List<JsonObject> records) {
            mealType = TYPES[index];
            label = LABELS[index];
            this.records = Collections.unmodifiableList(new ArrayList<>(records));
            totalCalories = sumCalories(records);
        }

        /** Unknown meal types stay visible, but must not be silently reassigned on creation. */
        public boolean canAdd() {
            return !"UNKNOWN".equals(mealType);
        }
    }

    /** Always returns the four standard meals in display order, then unclassified records if any. */
    public static List<Group> group(JsonArray foods) {
        List<List<JsonObject>> rows = new ArrayList<>(TYPES.length);
        for (int i = 0; i < TYPES.length; i++) rows.add(new ArrayList<>());
        if (foods != null) {
            for (JsonElement element : foods) {
                if (element != null && element.isJsonObject()) {
                    JsonObject record = element.getAsJsonObject();
                    rows.get(groupIndex(record)).add(record.deepCopy());
                }
            }
        }
        List<Group> groups = new ArrayList<>(TYPES.length);
        for (int i = 0; i < TYPES.length; i++) {
            if (i < 4 || !rows.get(i).isEmpty()) groups.add(new Group(i, rows.get(i)));
        }
        return Collections.unmodifiableList(groups);
    }

    /** Exact saved row calories, with the same unknown-value handling as the meal total. */
    public static Long calories(JsonObject record) {
        return savedCalories(record == null ? null : record.get("calories"));
    }

    private static int groupIndex(JsonObject record) {
        JsonElement element = record.get("mealType");
        if (element != null && element.isJsonPrimitive() && element.getAsJsonPrimitive().isString()) {
            String mealType = element.getAsString();
            for (int i = 0; i < 4; i++) if (TYPES[i].equals(mealType)) return i;
        }
        return 4;
    }

    private static Long sumCalories(List<JsonObject> records) {
        long sum = 0;
        for (JsonObject record : records) {
            Long calories = calories(record);
            if (calories == null) return null;
            try {
                sum = Math.addExact(sum, calories);
            } catch (ArithmeticException exception) {
                return null;
            }
        }
        return sum;
    }

    private static Long savedCalories(JsonElement element) {
        if (element == null || !element.isJsonPrimitive()) return null;
        JsonPrimitive primitive = element.getAsJsonPrimitive();
        if (!primitive.isNumber()) return null;
        String text = primitive.getAsString();
        if (text.length() > MAX_NUMBER_TEXT_LENGTH) return null;
        try {
            BigDecimal value = new BigDecimal(text);
            if (value.signum() < 0) return null;
            if (value.signum() == 0) return 0L;
            // Bound hostile exponents before integral conversion, without rounding saved values.
            if ((long) value.precision() - value.scale() > 19
                    || value.stripTrailingZeros().scale() > 0) return null;
            return value.longValueExact();
        } catch (NumberFormatException | ArithmeticException exception) {
            return null;
        }
    }
}
