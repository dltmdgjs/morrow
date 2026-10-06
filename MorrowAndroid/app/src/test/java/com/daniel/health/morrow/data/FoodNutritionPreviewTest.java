package com.daniel.health.morrow.data;

import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;
import org.junit.Test;
import static org.junit.Assert.*;

public final class FoodNutritionPreviewTest {
    @Test public void catalogScalesNutritionForDoubledAndHalvedPortions() {
        var doubled = catalog("200", member("2000"));
        assertDecimal("296", doubled.calories);
        assertDecimal("3.90", doubled.carbohydrate);
        assertDecimal("40.40", doubled.protein);
        assertDecimal("13.02", doubled.fat);
        assertTrue(doubled.quantityValid);
        assertEquals(FoodNutritionPreview.Source.CATALOG, doubled.source);
        var halved = catalog("50", member("2000"));
        assertDecimal("74", halved.calories);
        assertDecimal("0.98", halved.carbohydrate);
        assertDecimal("10.10", halved.protein);
        assertDecimal("3.26", halved.fat);
    }

    @Test public void catalogUsesNutritionBasisRatherThanServingWeight() {
        JsonObject food = food();
        food.addProperty("servingWeight", "60");
        var preview = calculate(false, food, null, false, values("60"), null);
        assertDecimal("89", preview.calories);
        assertDecimal("12.12", preview.protein);
    }

    @Test public void catalogCaloriesMirrorServerTwoStageRounding() {
        JsonObject food = food();
        food.addProperty("calories", "1.49");
        food.addProperty("baseAmount", "100");
        var preview = calculate(false, food, null, false, values("100.34"), null);
        assertDecimal("2", preview.calories); // 1.495066 -> 1.50 -> 2.
    }

    @Test public void scaledCaloriesOutsideTheServerIntegerRangeAreUnavailable() {
        JsonObject food = food();
        food.addProperty("baseAmount", "1");
        food.addProperty("calories", "99999999");
        assertNull(calculate(false, food, null, false, values("100"), null).calories);
        JsonObject record = record();
        record.addProperty("amount", "1");
        record.addProperty("calories", Integer.MAX_VALUE);
        assertNull(calculate(false, food(), record, true, values("2"), null).calories);
        assertDecimal("2147483647", calculate(false, food(), record, true, values("1"), null).calories);
    }

    @Test public void savedSnapshotUsesOriginalNutritionNotCurrentCatalog() {
        JsonObject record = record();
        JsonObject food = food();
        food.addProperty("calories", "900");
        var preview = calculate(false, food, record, true, values("200"), member("2000"));
        assertDecimal("331", preview.calories); // 248 * 200 / 150, integer HALF_UP.
        assertDecimal("40.00", preview.carbohydrate);
        assertDecimal("6.67", preview.protein);
        assertDecimal("2.67", preview.fat);
        assertEquals(FoodNutritionPreview.Source.SAVED_RECORD, preview.source);
    }

    @Test public void equalSnapshotAmountPreservesStoredNumbersAndMissingNutrition() {
        JsonObject record = record();
        record.addProperty("carbohydrate", "30.0");
        record.remove("protein");
        var preview = calculate(false, food(), record, true, values("150.00"), null);
        assertEquals(new BigDecimal("30.0"), preview.carbohydrate);
        assertDecimal("248", preview.calories);
        assertNull(preview.protein);
    }

    @Test public void changedSnapshotWithPartialNutritionNeverFillsMissingFieldsFromCatalog() {
        JsonObject record = record();
        record.add("fat", JsonNull.INSTANCE);
        var preview = calculate(false, food(), record, true, values("75"), null);
        assertDecimal("124", preview.calories);
        assertDecimal("15.00", preview.carbohydrate);
        assertDecimal("2.50", preview.protein);
        assertNull(preview.fat);
    }

    @Test public void manualNutritionIsWholePortionAndNeverMultipliedByQuantity() {
        Map<String, String> values = manual("50");
        var first = calculate(true, food(), record(), true, values, member("2000"));
        values.put("amount", "200");
        var second = calculate(true, food(), record(), true, values, member("2000"));
        assertDecimal("123", first.calories);
        assertDecimal("12.34", first.carbohydrate);
        assertDecimal("5", first.protein);
        assertDecimal("0", first.fat);
        assertEquals(first.calories, second.calories);
        assertEquals(first.carbohydrate, second.carbohydrate);
        assertEquals(FoodNutritionPreview.Source.MANUAL, second.source);
    }

    @Test public void manualMissingAndInvalidNutrientsAreUnknownButRealZeroIsZero() {
        Map<String, String> values = manual("100");
        values.put("calories", "");
        values.put("carbohydrate", "invalid");
        values.put("protein", "-1");
        var preview = calculate(true, null, null, false, values, null);
        assertNull(preview.calories);
        assertNull(preview.carbohydrate);
        assertNull(preview.protein);
        assertDecimal("0", preview.fat);
    }

    @Test public void manualCaloriesAndMacrosRespectRequestValidation() {
        for (String invalid : new String[]{"1.1", "1e2", "NaN", "2147483648", "-1"}) {
            Map<String, String> values = manual("100");
            values.put("calories", invalid);
            assertNull(calculate(true, null, null, false, values, null).calories);
        }
        for (String invalid : new String[]{"1.001", "1000000", "Infinity", "-1"}) {
            Map<String, String> values = manual("100");
            values.put("carbohydrate", invalid);
            assertNull(calculate(true, null, null, false, values, null).carbohydrate);
        }
    }

    @Test public void invalidQuantityHidesNutritionForEveryInputMode() {
        for (String invalid : new String[]{"", "0", "-1", "NaN", "Infinity", "invalid", "1.001", "1000000", "1e2147483647"}) {
            for (boolean manual : new boolean[]{false, true}) {
                var preview = calculate(manual, food(), null, false, manual(invalid), member("2000"));
                assertFalse("Invalid quantity: " + invalid, preview.quantityValid);
                assertNull(preview.calories);
                assertNull(preview.carbohydrate);
                assertNull(preview.protein);
                assertNull(preview.fat);
                assertTrue(preview.hasGoals);
            }
        }
    }

    @Test public void validQuantityBoundaryAndScientificNotationMatchPayloads() {
        assertTrue(catalog("999999.99", null).quantityValid);
        assertTrue(catalog("0.01", null).quantityValid);
        assertTrue(catalog("1e2", null).quantityValid);
        assertTrue(catalog(" +100.00 ", null).quantityValid);
    }

    @Test public void missingQuantityNeverUsesProvidedDefaultOrOriginalAmount() {
        JsonObject food = food();
        food.addProperty("servingWeight", "60");
        assertNull(calculate(false, food, null, false, null, null).calories);
        assertNull(calculate(false, food, record(), true, new HashMap<>(), null).calories);
    }

    @Test public void unknownBasisDoesNotGuessOneHundredOrSavedPortion() {
        for (String invalid : new String[]{"", "0", "-1", "NaN", "1e2147483647", "100000000"}) {
            JsonObject food = food();
            food.addProperty("baseAmount", invalid);
            assertNull(calculate(false, food, null, false, values("100"), null).calories);
            JsonObject record = record();
            record.addProperty("amount", invalid);
            assertNull(calculate(false, food(), record, true, values("100"), null).calories);
        }
    }

    @Test public void catalogPartialNutritionRetainsKnownZeroAndOtherAvailableNutrients() {
        JsonObject food = food();
        food.remove("calories");
        food.addProperty("carbohydrate", "0.00");
        food.add("protein", new JsonObject());
        var preview = calculate(false, food, null, false, values("200"), null);
        assertNull(preview.calories);
        assertDecimal("0.00", preview.carbohydrate);
        assertNull(preview.protein);
        assertDecimal("13.02", preview.fat);
    }

    @Test public void malformedJsonAndUnboundedDecimalsAreUnavailable() {
        JsonObject food = food();
        food.add("calories", new JsonArray());
        food.addProperty("carbohydrate", true);
        food.addProperty("protein", "0e2147483647");
        food.addProperty("fat", "1e-2147483647");
        var preview = calculate(false, food, null, false, values("100"), null);
        assertNull(preview.calories);
        assertNull(preview.carbohydrate);
        assertNull(preview.protein);
        assertNull(preview.fat);
        food.addProperty("calories", "100000000");
        assertNull(calculate(false, food, null, false, values("100"), null).calories);
    }

    @Test public void appPlanGoalsUseExistingFiftyTwentyThirtyAllocation() {
        var preview = catalog("100", member("2000"));
        assertTrue(preview.hasGoals);
        assertDecimal("2000", preview.calorieGoal);
        assertDecimal("250.0", preview.carbohydrateGoal);
        assertDecimal("100.0", preview.proteinGoal);
        assertDecimal("66.7", preview.fatGoal);
        var rounded = catalog("100", member("1501"));
        assertDecimal("187.6", rounded.carbohydrateGoal);
        assertDecimal("75.1", rounded.proteinGoal);
        assertDecimal("50.0", rounded.fatGoal);
    }

    @Test public void incompleteProfileOrUnavailableGoalNeverGetsFallbackTargets() {
        assertNoGoals(catalog("100", null));
        JsonObject member = member("2000");
        member.remove("profileCompleted");
        assertNoGoals(catalog("100", member));
        member.addProperty("profileCompleted", false);
        assertNoGoals(catalog("100", member));
        member.addProperty("profileCompleted", "true");
        assertNoGoals(catalog("100", member));
        for (String invalid : new String[]{"", "0", "-1", "NaN", "Infinity", "1e2147483647", "2147483648"}) {
            assertNoGoals(catalog("100", member(invalid)));
        }
        member = member("2000");
        member.remove("dailyCalorieGoal");
        assertNoGoals(catalog("100", member));
    }

    @Test public void percentagesRemainUncappedAndDistinguishUnknownFromZero() {
        assertDecimal("150.0", FoodNutritionPreview.percentage(new BigDecimal("300"), new BigDecimal("200")));
        assertDecimal("0.0", FoodNutritionPreview.percentage(BigDecimal.ZERO, new BigDecimal("200")));
        assertDecimal("33.3", FoodNutritionPreview.percentage(BigDecimal.ONE, new BigDecimal("3")));
        assertNull(FoodNutritionPreview.percentage(null, new BigDecimal("200")));
        assertNull(FoodNutritionPreview.percentage(BigDecimal.ONE, null));
        assertNull(FoodNutritionPreview.percentage(BigDecimal.ONE, BigDecimal.ZERO));
        assertNull(FoodNutritionPreview.percentage(new BigDecimal("-1"), BigDecimal.ONE));
        assertNull(FoodNutritionPreview.percentage(new BigDecimal("1e2147483647"), BigDecimal.ONE));
        assertNull(FoodNutritionPreview.percentage(BigDecimal.ONE, new BigDecimal("1e-2147483647")));
    }

    @Test public void noSelectedCatalogIsUnknownEvenWithValidQuantity() {
        var preview = calculate(false, null, null, false, values("100"), member("2000"));
        assertTrue(preview.quantityValid);
        assertNull(preview.calories);
        assertEquals(FoodNutritionPreview.Source.NONE, preview.source);
    }

    @Test public void previewDoesNotMutateAnySourceObjectOrEnteredText() {
        JsonObject food = food(), record = record(), member = member("2000");
        JsonObject expectedFood = food.deepCopy(), expectedRecord = record.deepCopy(), expectedMember = member.deepCopy();
        Map<String, String> values = manual(" +200.00 ");
        Map<String, String> expectedValues = new HashMap<>(values);
        calculate(false, food, record, true, values, member);
        calculate(false, food, record, false, values, member);
        calculate(true, food, record, false, values, member);
        assertEquals(expectedFood, food);
        assertEquals(expectedRecord, record);
        assertEquals(expectedMember, member);
        assertEquals(expectedValues, values);
    }

    private static FoodNutritionPreview.Preview calculate(boolean manual, JsonObject food, JsonObject record,
                                                        boolean snapshot, Map<String, String> values, JsonObject member) {
        return FoodNutritionPreview.calculate(manual, food, record, snapshot, values, member);
    }

    private static FoodNutritionPreview.Preview catalog(String amount, JsonObject member) {
        return calculate(false, food(), null, false, values(amount), member);
    }

    private static Map<String, String> values(String amount) {
        Map<String, String> result = new HashMap<>();
        result.put("amount", amount);
        return result;
    }

    private static Map<String, String> manual(String amount) {
        Map<String, String> result = values(amount);
        result.put("calories", "123"); result.put("carbohydrate", "12.34");
        result.put("protein", "5"); result.put("fat", "0");
        return result;
    }

    private static JsonObject food() {
        JsonObject result = new JsonObject();
        result.addProperty("baseAmount", "100");
        result.addProperty("calories", "148"); result.addProperty("carbohydrate", "1.95");
        result.addProperty("protein", "20.2"); result.addProperty("fat", "6.51");
        return result;
    }

    private static JsonObject record() {
        JsonObject result = new JsonObject();
        result.addProperty("amount", "150"); result.addProperty("calories", 248);
        result.addProperty("carbohydrate", "30.00"); result.addProperty("protein", "5.00");
        result.addProperty("fat", "2.00");
        return result;
    }

    private static JsonObject member(String calories) {
        JsonObject result = new JsonObject();
        result.addProperty("profileCompleted", true);
        result.addProperty("dailyCalorieGoal", calories);
        return result;
    }

    private static void assertDecimal(String expected, BigDecimal actual) {
        assertNotNull(actual);
        assertEquals(0, new BigDecimal(expected).compareTo(actual));
    }

    private static void assertNoGoals(FoodNutritionPreview.Preview preview) {
        assertFalse(preview.hasGoals);
        assertNull(preview.calorieGoal);
        assertNull(preview.carbohydrateGoal);
        assertNull(preview.proteinGoal);
        assertNull(preview.fatGoal);
    }
}
