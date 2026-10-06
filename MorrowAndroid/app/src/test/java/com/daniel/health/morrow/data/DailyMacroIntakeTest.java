package com.daniel.health.morrow.data;

import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import java.math.BigDecimal;
import org.junit.Test;
import static org.junit.Assert.*;

public final class DailyMacroIntakeTest {
    @Test public void dailyTotalsAreReadExactlyWithoutPortionRescalingOrRounding() {
        JsonObject nutrition = nutrition("120.35", "72.60", "34.09");
        nutrition.addProperty("amount", "200");
        nutrition.addProperty("baseAmount", "100");
        var summary = DailyMacroIntake.calculate(nutrition, member("2000"));
        assertEquals(new BigDecimal("120.35"), summary.carbohydrate);
        assertEquals(new BigDecimal("72.60"), summary.protein);
        assertEquals(new BigDecimal("34.09"), summary.fat);
        assertDecimal("250.0", summary.targets.carbohydrate);
        assertDecimal("100.0", summary.targets.protein);
        assertDecimal("66.7", summary.targets.fat);
    }

    @Test public void numericAndStringValuesKeepDecimalPrecisionWithoutDoubleConversion() {
        JsonObject nutrition = nutrition("999999999999999999.99", "0.123456789012345678", "0.00");
        nutrition.addProperty("carbohydrate", new BigDecimal("999999999999999999.99"));
        var summary = DailyMacroIntake.calculate(nutrition, null);
        assertEquals(new BigDecimal("999999999999999999.99"), summary.carbohydrate);
        assertEquals(new BigDecimal("0.123456789012345678"), summary.protein);
        assertEquals(new BigDecimal("0.00"), summary.fat);
    }

    @Test public void accumulatedTotalsMayExceedThePerRecordSixDigitLimit() {
        var summary = DailyMacroIntake.calculate(nutrition("1999999.98", "1000000", "9e6"), member("2000"));
        assertDecimal("1999999.98", summary.carbohydrate);
        assertDecimal("1000000", summary.protein);
        assertDecimal("9000000", summary.fat);
        assertDecimal("1000000.0", FoodNutritionPreview.percentage(summary.protein, summary.targets.protein));
    }

    @Test public void trueZeroTotalsAreAvailableAndHaveZeroProgress() {
        JsonObject nutrition = nutrition("0", "0.00", "0e-2");
        var summary = DailyMacroIntake.calculate(nutrition, member("2000"));
        assertDecimal("0", summary.carbohydrate);
        assertDecimal("0", summary.protein);
        assertDecimal("0", summary.fat);
        assertDecimal("0.0", FoodNutritionPreview.percentage(summary.carbohydrate, summary.targets.carbohydrate));
    }

    @Test public void missingSummaryIsUnknownEvenWhenTargetsAreKnown() {
        var summary = DailyMacroIntake.calculate(null, member("2000"));
        assertNull(summary.carbohydrate);
        assertNull(summary.protein);
        assertNull(summary.fat);
        assertTrue(summary.targets.available);
    }

    @Test public void partialSummaryRetainsKnownNutrientsAndDoesNotInventMissingZero() {
        JsonObject nutrition = nutrition("15.40", "0", "7.5");
        nutrition.remove("fat");
        var summary = DailyMacroIntake.calculate(nutrition, member("2000"));
        assertDecimal("15.40", summary.carbohydrate);
        assertDecimal("0", summary.protein);
        assertNull(summary.fat);
        nutrition.add("carbohydrate", JsonNull.INSTANCE);
        summary = DailyMacroIntake.calculate(nutrition, member("2000"));
        assertNull(summary.carbohydrate);
        assertDecimal("0", summary.protein);
        assertNull(summary.fat);
    }

    @Test public void malformedNutrientFieldsAreIndependentAndUnavailable() {
        JsonObject nutrition = nutrition("15.4", "9.7", "0");
        nutrition.add("carbohydrate", new JsonArray());
        nutrition.addProperty("protein", true);
        var summary = DailyMacroIntake.calculate(nutrition, null);
        assertNull(summary.carbohydrate);
        assertNull(summary.protein);
        assertDecimal("0", summary.fat);
        nutrition.add("fat", new JsonObject());
        assertNull(DailyMacroIntake.calculate(nutrition, null).fat);
    }

    @Test public void invalidNegativeAndUnboundedValuesNeverReachFormattingOrGaugeArithmetic() {
        for (String invalid : new String[]{"", " ", "invalid", "--1", "-0.01", "NaN", "Infinity",
                "1e2147483647", "0e2147483647", "1e-2147483647", "1e18", "1e-19",
                "12345678901234567890123456789012345678901234567890123456789012345"}) {
            var summary = DailyMacroIntake.calculate(nutrition(invalid, "12.34", "0"), null);
            assertNull("Invalid daily total: " + invalid, summary.carbohydrate);
            assertDecimal("12.34", summary.protein);
            assertDecimal("0", summary.fat);
        }
        JsonObject nonfinite = nutrition("1", "2", "3");
        nonfinite.addProperty("carbohydrate", Double.NaN);
        nonfinite.addProperty("protein", Double.POSITIVE_INFINITY);
        var summary = DailyMacroIntake.calculate(nonfinite, null);
        assertNull(summary.carbohydrate);
        assertNull(summary.protein);
        assertDecimal("3", summary.fat);
    }

    @Test public void safeScientificNotationAndSmallValuesArePreserved() {
        var summary = DailyMacroIntake.calculate(nutrition(" +1.25e3 ", "1e-18", "0.0001"), member("2000"));
        assertDecimal("1250", summary.carbohydrate);
        assertDecimal("0.000000000000000001", summary.protein);
        assertDecimal("0.0001", summary.fat);
        assertNotNull(FoodNutritionPreview.percentage(summary.protein, summary.targets.protein));
    }

    @Test public void targetsAreOptionalAndNeverChangeActualTotals() {
        JsonObject nutrition = nutrition("300.1", "110", "80");
        var withoutMember = DailyMacroIntake.calculate(nutrition, null);
        assertFalse(withoutMember.targets.available);
        assertDecimal("300.1", withoutMember.carbohydrate);
        JsonObject incomplete = member("2000");
        incomplete.addProperty("profileCompleted", false);
        var withoutProfile = DailyMacroIntake.calculate(nutrition, incomplete);
        assertFalse(withoutProfile.targets.available);
        assertEquals(withoutMember.carbohydrate, withoutProfile.carbohydrate);
        var missingGoal = DailyMacroIntake.calculate(nutrition, member("0"));
        assertFalse(missingGoal.targets.available);
        assertDecimal("110", missingGoal.protein);
    }

    @Test public void overTargetProgressIsNotCappedInTheDataModel() {
        var summary = DailyMacroIntake.calculate(nutrition("375", "150", "100.05"), member("2000"));
        assertDecimal("150.0", FoodNutritionPreview.percentage(summary.carbohydrate, summary.targets.carbohydrate));
        assertDecimal("150.0", FoodNutritionPreview.percentage(summary.protein, summary.targets.protein));
        assertDecimal("150.0", FoodNutritionPreview.percentage(summary.fat, summary.targets.fat));
    }

    @Test public void summaryReadsActualTotalsOnlyRatherThanRecordOrCatalogFallbacks() {
        JsonObject nutrition = new JsonObject();
        nutrition.add("foods", new JsonArray());
        nutrition.add("food", nutrition("20", "10", "5"));
        nutrition.add("catalog", nutrition("30", "15", "7"));
        var summary = DailyMacroIntake.calculate(nutrition, member("2000"));
        assertNull(summary.carbohydrate);
        assertNull(summary.protein);
        assertNull(summary.fat);
    }

    @Test public void calculateDoesNotMutateDailySummaryOrMember() {
        JsonObject nutrition = nutrition(" +100.35 ", "0", "8.05");
        JsonObject member = member("2000");
        JsonObject originalNutrition = nutrition.deepCopy(), originalMember = member.deepCopy();
        DailyMacroIntake.calculate(nutrition, member);
        assertEquals(originalNutrition, nutrition);
        assertEquals(originalMember, member);
    }

    private static JsonObject nutrition(String carbohydrate, String protein, String fat) {
        JsonObject nutrition = new JsonObject();
        nutrition.addProperty("carbohydrate", carbohydrate);
        nutrition.addProperty("protein", protein);
        nutrition.addProperty("fat", fat);
        return nutrition;
    }

    private static JsonObject member(String calories) {
        JsonObject member = new JsonObject();
        member.addProperty("profileCompleted", true);
        member.addProperty("dailyCalorieGoal", calories);
        return member;
    }

    private static void assertDecimal(String expected, BigDecimal actual) {
        assertNotNull(actual);
        assertEquals(0, new BigDecimal(expected).compareTo(actual));
    }
}
