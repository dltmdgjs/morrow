package com.daniel.health.morrow.data;

import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import java.math.BigDecimal;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public final class MealRecordGroupsTest {
    @Test public void nullAndEmptyInputAlwaysKeepFourStandardMealsInOrder() {
        for (JsonArray foods : new JsonArray[]{null, new JsonArray()}) {
            List<MealRecordGroups.Group> groups = MealRecordGroups.group(foods);
            assertEquals(4, groups.size());
            String[] types = {"BREAKFAST", "LUNCH", "DINNER", "SNACK"};
            String[] labels = {"아침", "점심", "저녁", "간식"};
            for (int i = 0; i < groups.size(); i++) {
                assertEquals(types[i], groups.get(i).mealType);
                assertEquals(labels[i], groups.get(i).label);
                assertTrue(groups.get(i).records.isEmpty());
                assertEquals(Long.valueOf(0), groups.get(i).totalCalories);
                assertTrue(groups.get(i).canAdd());
            }
        }
    }

    @Test public void interleavedMealsAreGroupedWithPerMealOrderAndStoredCalorieTotals() {
        JsonArray foods = foods(
                record(1, "DINNER", "저녁", 600),
                record(2, "BREAKFAST", "김치볶음", 106),
                record(3, "SNACK", "사과", 80),
                record(4, "LUNCH", "점심", 500),
                record(5, "BREAKFAST", "국밥", 416));
        List<MealRecordGroups.Group> groups = MealRecordGroups.group(foods);
        assertEquals(4, groups.size());
        assertEquals(Long.valueOf(522), groups.get(0).totalCalories);
        assertEquals("김치볶음", groups.get(0).records.get(0).get("foodName").getAsString());
        assertEquals("국밥", groups.get(0).records.get(1).get("foodName").getAsString());
        assertEquals(2, groups.get(0).records.get(0).get("id").getAsLong());
        assertEquals(5, groups.get(0).records.get(1).get("id").getAsLong());
        assertEquals(Long.valueOf(500), groups.get(1).totalCalories);
        assertEquals(Long.valueOf(600), groups.get(2).totalCalories);
        assertEquals(Long.valueOf(80), groups.get(3).totalCalories);
    }

    @Test public void equalNamesAndEvenIdenticalRecordsAreNeverDeduplicated() {
        JsonObject first = record(1, "BREAKFAST", "계란", 80);
        JsonObject second = record(2, "BREAKFAST", "계란", 80);
        MealRecordGroups.Group group = MealRecordGroups.group(foods(first, second, first)).get(0);
        assertEquals(3, group.records.size());
        assertEquals(Long.valueOf(240), group.totalCalories);
        assertEquals(1, group.records.get(0).get("id").getAsLong());
        assertEquals(2, group.records.get(1).get("id").getAsLong());
        assertEquals(1, group.records.get(2).get("id").getAsLong());
    }

    @Test public void missingAndUnrecognizedMealTypesAppendAnUnclassifiedGroup() {
        JsonObject missing = record(1, "BREAKFAST", "첫 메뉴", 100);
        missing.remove("mealType");
        JsonObject nil = record(2, "BREAKFAST", "둘째 메뉴", 200);
        nil.add("mealType", JsonNull.INSTANCE);
        JsonObject object = record(3, "BREAKFAST", "셋째 메뉴", 300);
        object.add("mealType", new JsonObject());
        JsonObject numeric = record(4, "BREAKFAST", "넷째 메뉴", 400);
        numeric.addProperty("mealType", 1);
        List<MealRecordGroups.Group> groups = MealRecordGroups.group(foods(
                missing, nil, object, numeric,
                record(5, "breakfast", "다섯째 메뉴", 500),
                record(6, " BREAKFAST ", "여섯째 메뉴", 600),
                record(7, "BRUNCH", "일곱째 메뉴", 700)));
        assertEquals(5, groups.size());
        MealRecordGroups.Group unknown = groups.get(4);
        assertEquals("UNKNOWN", unknown.mealType);
        assertEquals("미분류", unknown.label);
        assertFalse(unknown.canAdd());
        assertEquals(7, unknown.records.size());
        assertEquals(Long.valueOf(2800), unknown.totalCalories);
        for (int i = 0; i < 7; i++) assertEquals(i + 1, unknown.records.get(i).get("id").getAsLong());
    }

    @Test public void malformedNonObjectRowsAreSkippedButEmptyObjectIsPreserved() {
        JsonArray foods = new JsonArray();
        foods.add(JsonNull.INSTANCE);
        foods.add("invalid");
        foods.add(9);
        foods.add(true);
        foods.add(new JsonArray());
        foods.add(new JsonObject());
        foods.add(record(1, "LUNCH", "점심", 400));
        List<MealRecordGroups.Group> groups = MealRecordGroups.group(foods);
        assertEquals(5, groups.size());
        assertEquals(1, groups.get(1).records.size());
        assertEquals(Long.valueOf(400), groups.get(1).totalCalories);
        assertEquals(1, groups.get(4).records.size());
        assertNull(groups.get(4).totalCalories);
    }

    @Test public void missingCaloriesAreUnknownInsteadOfZeroOrAPartialSum() {
        JsonObject missing = record(2, "BREAKFAST", "미상", 100);
        missing.remove("calories");
        List<MealRecordGroups.Group> groups = MealRecordGroups.group(foods(
                record(1, "BREAKFAST", "김치볶음", 106), missing,
                record(3, "LUNCH", "점심", 0)));
        assertNull(groups.get(0).totalCalories);
        assertEquals(Long.valueOf(0), groups.get(1).totalCalories);
        assertEquals(Long.valueOf(0), groups.get(2).totalCalories);
    }

    @Test public void invalidSavedCalorieValuesDoNotRoundOrCoerce() {
        for (String calories : new String[]{"null", "true", "false", "\"106\"", "\"\"", "[]", "{}",
                "-1", "106.5", "1e-2147483647", "1e2147483647", "9223372036854775808"}) {
            JsonObject record = record(1, "BREAKFAST", "음식", 100);
            record.add("calories", JsonParser.parseString(calories));
            MealRecordGroups.Group group = MealRecordGroups.group(foods(record)).get(0);
            assertNull(calories, group.totalCalories);
            assertEquals(1, group.records.size());
        }
    }

    @Test public void nonFiniteAndExcessiveNumberTextAreUnknown() {
        for (Number invalid : new Number[]{Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY,
                new BigDecimal("106.00000000000000000000000000000000000000000000000000000000000000000")}) {
            JsonObject record = record(1, "BREAKFAST", "음식", 100);
            record.add("calories", new JsonPrimitive(invalid));
            assertNull(MealRecordGroups.group(foods(record)).get(0).totalCalories);
        }
    }

    @Test public void publicCalorieHelperMatchesTotalsAndAcceptsNullRecord() {
        assertNull(MealRecordGroups.calories(null));
        JsonObject record = record(1, "BREAKFAST", "음식", 106);
        assertEquals(Long.valueOf(106), MealRecordGroups.calories(record));
        record.addProperty("calories", 106.5);
        assertNull(MealRecordGroups.calories(record));
        assertNull(MealRecordGroups.group(foods(record)).get(0).totalCalories);
    }

    @Test public void mathematicallyIntegralNumbersKeepExactValuesWithoutRounding() {
        JsonObject first = record(1, "BREAKFAST", "첫 음식", 100);
        first.add("calories", JsonParser.parseString("106.0"));
        JsonObject second = record(2, "BREAKFAST", "둘째 음식", 100);
        second.add("calories", JsonParser.parseString("4.16e2"));
        assertEquals(Long.valueOf(522), MealRecordGroups.group(foods(first, second)).get(0).totalCalories);
    }

    @Test public void maximumLongIsExactAndOverflowMakesOnlyAffectedMealUnknown() {
        JsonObject max = record(1, "BREAKFAST", "첫 음식", Long.MAX_VALUE);
        assertEquals(Long.valueOf(Long.MAX_VALUE), MealRecordGroups.group(foods(max)).get(0).totalCalories);
        List<MealRecordGroups.Group> groups = MealRecordGroups.group(foods(
                max, record(2, "BREAKFAST", "둘째 음식", 1), record(3, "LUNCH", "다른 끼니", 400)));
        assertNull(groups.get(0).totalCalories);
        assertEquals(Long.valueOf(400), groups.get(1).totalCalories);
        assertEquals(2, groups.get(0).records.size());
    }

    @Test public void zeroCaloriesIncludingExponentZeroRemainKnownZero() {
        for (String calories : new String[]{"0", "0.00", "-0", "0e2147483647"}) {
            JsonObject record = record(1, "BREAKFAST", "음식", 100);
            record.add("calories", JsonParser.parseString(calories));
            assertEquals(calories, Long.valueOf(0), MealRecordGroups.group(foods(record)).get(0).totalCalories);
        }
    }

    @Test public void groupingDoesNotMutateSourceOrInferFromDate() {
        JsonObject first = record(1, "DINNER", "저녁", 400);
        first.addProperty("date", "2026-10-24");
        first.addProperty("amount", 800.0);
        first.addProperty("unit", "g");
        first.addProperty("createdAt", "2026-10-24T07:00:00");
        JsonArray foods = foods(first);
        String snapshot = foods.toString();
        List<MealRecordGroups.Group> groups = MealRecordGroups.group(foods);
        assertEquals(snapshot, foods.toString());
        assertTrue(groups.get(0).records.isEmpty());
        assertEquals(first, groups.get(2).records.get(0));
        assertNotSame(first, groups.get(2).records.get(0));
    }

    @Test public void sourceAndGroupedRecordsHaveNoSharedNestedObjects() {
        JsonObject source = record(1, "BREAKFAST", "음식", 100);
        JsonObject nested = new JsonObject();
        nested.addProperty("value", "original");
        source.add("metadata", nested);
        JsonArray foods = foods(source);
        MealRecordGroups.Group group = MealRecordGroups.group(foods).get(0);
        JsonObject grouped = group.records.get(0);
        grouped.addProperty("foodName", "changed");
        grouped.getAsJsonObject("metadata").addProperty("value", "grouped");
        assertEquals("음식", source.get("foodName").getAsString());
        assertEquals("original", nested.get("value").getAsString());
        source.addProperty("calories", 999);
        nested.addProperty("sourceOnly", true);
        foods.add(record(2, "BREAKFAST", "다른 음식", 20));
        assertEquals(100, grouped.get("calories").getAsLong());
        assertFalse(grouped.getAsJsonObject("metadata").has("sourceOnly"));
        assertEquals(1, group.records.size());
        assertEquals(Long.valueOf(100), group.totalCalories);
    }

    @Test public void outerAndPerMealListsAreUnmodifiable() {
        List<MealRecordGroups.Group> groups = MealRecordGroups.group(foods(record(1, "BREAKFAST", "음식", 100)));
        try {
            groups.clear();
            fail("Outer groups must be immutable");
        } catch (UnsupportedOperationException expected) { }
        try {
            groups.get(0).records.add(record(2, "BREAKFAST", "다른 음식", 200));
            fail("Meal record lists must be immutable");
        } catch (UnsupportedOperationException expected) { }
        try {
            groups.get(1).records.clear();
            fail("Empty meal record lists must be immutable");
        } catch (UnsupportedOperationException expected) { }
    }

    private static JsonObject record(long id, String mealType, String name, long calories) {
        JsonObject record = new JsonObject();
        record.addProperty("id", id);
        record.addProperty("mealType", mealType);
        record.addProperty("foodName", name);
        record.addProperty("calories", calories);
        return record;
    }

    private static JsonArray foods(JsonObject... records) {
        JsonArray foods = new JsonArray();
        for (JsonObject record : records) foods.add(record);
        return foods;
    }
}
