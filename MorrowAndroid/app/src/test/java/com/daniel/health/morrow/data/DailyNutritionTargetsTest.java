package com.daniel.health.morrow.data;

import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import java.math.BigDecimal;
import java.util.Map;
import org.junit.Test;
import static org.junit.Assert.*;

public final class DailyNutritionTargetsTest {
    @Test public void completedProfileUsesStoredDailyGoalAndExistingAllocation() {
        var targets = DailyNutritionTargets.forMember(member("2000"));
        assertTrue(targets.available);
        assertDecimal("2000", targets.calories);
        assertDecimal("250.0", targets.carbohydrate);
        assertDecimal("100.0", targets.protein);
        assertDecimal("66.7", targets.fat);
    }

    @Test public void eachMacroUsesOneDecimalHalfUpRounding() {
        var targets = DailyNutritionTargets.forMember(member("1501"));
        assertEquals(new BigDecimal("187.6"), targets.carbohydrate);
        assertEquals(new BigDecimal("75.1"), targets.protein);
        assertEquals(new BigDecimal("50.0"), targets.fat);
    }

    @Test public void targetsRequireActualCompletedBooleanRatherThanTruthyValues() {
        assertUnavailable(null);
        JsonObject member = member("2000");
        member.remove("profileCompleted");
        assertUnavailable(member);
        member.add("profileCompleted", JsonNull.INSTANCE);
        assertUnavailable(member);
        member.addProperty("profileCompleted", false);
        assertUnavailable(member);
        member.addProperty("profileCompleted", "true");
        assertUnavailable(member);
        member.addProperty("profileCompleted", 1);
        assertUnavailable(member);
        member.add("profileCompleted", new JsonObject());
        assertUnavailable(member);
        member.add("profileCompleted", new JsonArray());
        assertUnavailable(member);
    }

    @Test public void missingOrMalformedGoalsNeverGetDefaultTargets() {
        JsonObject member = member("2000");
        member.remove("dailyCalorieGoal");
        assertUnavailable(member);
        member.add("dailyCalorieGoal", JsonNull.INSTANCE);
        assertUnavailable(member);
        member.addProperty("dailyCalorieGoal", true);
        assertUnavailable(member);
        member.add("dailyCalorieGoal", new JsonObject());
        assertUnavailable(member);
        member.add("dailyCalorieGoal", new JsonArray());
        assertUnavailable(member);
        for (String invalid : new String[]{"", " ", "invalid", "0", "-1", "NaN", "Infinity",
                "2147483648", "1.001", "1e2147483647", "0e2147483647", "1e-2147483647"}) {
            assertUnavailable(member(invalid));
        }
        assertUnavailable(member("12345678901234567890123456789012345678901234567890123456789012345"));
    }

    @Test public void acceptedStoredGoalBoundaryAndNumberFormsRemainUnchanged() {
        assertDecimal("2147483647", DailyNutritionTargets.forMember(member("2147483647")).calories);
        assertDecimal("2000", DailyNutritionTargets.forMember(member(" +2e3 ")).calories);
        assertDecimal("1500.25", DailyNutritionTargets.forMember(member("1500.25")).calories);
        JsonObject numericMember = member("2000");
        numericMember.addProperty("dailyCalorieGoal", 2000);
        assertDecimal("250.0", DailyNutritionTargets.forMember(numericMember).carbohydrate);
        // Preserve existing preview behavior even for a tiny positive stored goal.
        var tiny = DailyNutritionTargets.forMember(member("0.01"));
        assertTrue(tiny.available);
        assertDecimal("0.0", tiny.carbohydrate);
    }

    @Test public void sharedTargetsAndPortionPreviewRemainIdenticalForEveryGoalState() {
        assertSamePreviewTargets(null);
        JsonObject incomplete = member("2000");
        incomplete.addProperty("profileCompleted", false);
        assertSamePreviewTargets(incomplete);
        for (String value : new String[]{"2000", "1501", "1500.25", "0.01", "2147483647", " +2e3 ",
                "", "0", "-1", "NaN", "Infinity", "2147483648", "1.001", "1e2147483647"}) {
            assertSamePreviewTargets(member(value));
        }
    }

    @Test public void readingTargetsDoesNotMutateTheMember() {
        JsonObject member = member(" +1500.25 ");
        JsonObject original = member.deepCopy();
        DailyNutritionTargets.forMember(member);
        assertEquals(original, member);
    }

    private static void assertSamePreviewTargets(JsonObject member) {
        var targets = DailyNutritionTargets.forMember(member);
        var preview = FoodNutritionPreview.calculate(false, null, null, false, Map.of("amount", "100"), member);
        assertEquals(targets.available, preview.hasGoals);
        assertEquals(targets.calories, preview.calorieGoal);
        assertEquals(targets.carbohydrate, preview.carbohydrateGoal);
        assertEquals(targets.protein, preview.proteinGoal);
        assertEquals(targets.fat, preview.fatGoal);
    }

    private static JsonObject member(String calories) {
        JsonObject member = new JsonObject();
        member.addProperty("profileCompleted", true);
        member.addProperty("dailyCalorieGoal", calories);
        return member;
    }

    private static void assertUnavailable(JsonObject member) {
        var targets = DailyNutritionTargets.forMember(member);
        assertFalse(targets.available);
        assertNull(targets.calories);
        assertNull(targets.carbohydrate);
        assertNull(targets.protein);
        assertNull(targets.fat);
    }

    private static void assertDecimal(String expected, BigDecimal actual) {
        assertNotNull(actual);
        assertEquals(0, new BigDecimal(expected).compareTo(actual));
    }
}
