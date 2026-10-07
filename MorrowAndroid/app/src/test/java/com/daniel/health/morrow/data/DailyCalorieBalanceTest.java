package com.daniel.health.morrow.data;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.math.BigDecimal;
import org.junit.Test;
import static org.junit.Assert.*;

public final class DailyCalorieBalanceTest {
    @Test public void recordedExerciseIsAddedToStoredGoalMinusRecordedIntake() {
        var balance = balance("2000", "1500", "300");
        assertTrue(balance.available);
        assertDecimal("2000", balance.goal);
        assertDecimal("1500", balance.intake);
        assertDecimal("300", balance.exerciseBurned);
        assertDecimal("800", balance.remaining);
    }

    @Test public void actualZeroExerciseRetainsTheExistingGoalMinusIntakeBalance() {
        var balance = balance("2000", "1500", "0");
        assertTrue(balance.available);
        assertDecimal("0", balance.exerciseBurned);
        assertDecimal("500", balance.remaining);
    }

    @Test public void actualZeroIntakeAndBurnRemainKnown() {
        var balance = balance("2000", "0", "0");
        assertTrue(balance.available);
        assertDecimal("0", balance.intake);
        assertDecimal("0", balance.exerciseBurned);
        assertDecimal("2000", balance.remaining);
    }

    @Test public void exactlyBalancedDayReturnsRealZero() {
        var balance = balance("2000", "2300", "300");
        assertTrue(balance.available);
        assertDecimal("0", balance.remaining);
    }

    @Test public void overBudgetBalanceRemainsSignedInsteadOfBeingClamped() {
        var balance = balance("2000", "2500", "300");
        assertTrue(balance.available);
        assertDecimal("-200", balance.remaining);
    }

    @Test public void exerciseBurnGreaterThanIntakeCanLeaveMoreThanTheBaseGoal() {
        var balance = balance("2000", "100", "500");
        assertTrue(balance.available);
        assertDecimal("2400", balance.remaining);
    }

    @Test public void goalPlusExerciseCannotOverflowIntegerArithmetic() {
        var balance = balance("2147483647", "0", "2147483647");
        assertTrue(balance.available);
        assertDecimal("4294967294", balance.remaining);
    }

    @Test public void missingGoalNeverGetsAGuessedDefault() {
        JsonObject member = member("2000");
        member.remove("dailyCalorieGoal");
        assertUnavailable(DailyCalorieBalance.calculate(intake("1500"), exercise("300"), member));
        member.addProperty("dailyCalorieGoal", "2000");
        member.addProperty("profileCompleted", false);
        assertUnavailable(DailyCalorieBalance.calculate(intake("1500"), exercise("300"), member));
        assertUnavailable(DailyCalorieBalance.calculate(intake("1500"), exercise("300"), null));
    }

    @Test public void missingIntakeIsNotAnActualZero() {
        var missingObject = DailyCalorieBalance.calculate(null, exercise("300"), member("2000"));
        assertUnavailable(missingObject);
        assertNull(missingObject.intake);
        assertDecimal("2000", missingObject.goal);
        assertDecimal("300", missingObject.exerciseBurned);
        assertUnavailable(DailyCalorieBalance.calculate(new JsonObject(), exercise("300"), member("2000")));
    }

    @Test public void missingExerciseIsNotAnActualZero() {
        var missingObject = DailyCalorieBalance.calculate(intake("1500"), null, member("2000"));
        assertUnavailable(missingObject);
        assertNull(missingObject.exerciseBurned);
        assertDecimal("2000", missingObject.goal);
        assertDecimal("1500", missingObject.intake);
        assertUnavailable(DailyCalorieBalance.calculate(intake("1500"), new JsonObject(), member("2000")));
    }

    @Test public void malformedTotalsDoNotBecomeZero() {
        for (JsonElement invalid : new JsonElement[]{JsonNull.INSTANCE, new JsonPrimitive(true),
                new JsonObject(), new JsonArray()}) {
            JsonObject nutrition = intake("1500");
            nutrition.add("totalCalories", invalid);
            assertUnavailable(DailyCalorieBalance.calculate(nutrition, exercise("300"), member("2000")));
            JsonObject exercise = exercise("300");
            exercise.add("totalCaloriesBurned", invalid);
            assertUnavailable(DailyCalorieBalance.calculate(intake("1500"), exercise, member("2000")));
        }
    }

    @Test public void invalidNegativeFractionalOrHostileTotalsAreRejected() {
        for (String invalid : new String[]{"", " ", "invalid", "-1", "NaN", "Infinity", "true",
                "2147483648", "0.5", "1.001", "1e2147483647", "0e2147483647", "1e-2147483647",
                "0e-2147483647", "12345678901234567890123456789012345678901234567890123456789012345"}) {
            var invalidIntake = balance("2000", invalid, "300");
            assertUnavailable(invalidIntake);
            assertNull(invalidIntake.intake);
            var invalidBurn = balance("2000", "1500", invalid);
            assertUnavailable(invalidBurn);
            assertNull(invalidBurn.exerciseBurned);
        }
    }

    @Test public void fractionalGoalUsesTheSameAcceptedGoalAsNutritionTargets() {
        JsonObject member = member("1500.25");
        var balance = DailyCalorieBalance.calculate(intake("1000"), exercise("100"), member);
        assertTrue(balance.available);
        assertEquals(DailyNutritionTargets.forMember(member).calories, balance.goal);
        assertDecimal("600.25", balance.remaining);
        assertDecimal("0.01", balance("0.01", "0", "0").remaining);
    }

    @Test public void numericApiTotalsAndEquivalentIntegerFormsAreAccepted() {
        JsonObject nutrition = new JsonObject();
        nutrition.addProperty("totalCalories", 1500);
        JsonObject exercise = new JsonObject();
        exercise.addProperty("totalCaloriesBurned", 300);
        var balance = DailyCalorieBalance.calculate(nutrition, exercise, member("2000"));
        assertTrue(balance.available);
        assertDecimal("800", balance.remaining);
        assertDecimal("800", balance(" +2e3 ", "1500.0", "3e2").remaining);
        assertDecimal("2000", balance("2000", "0.0", "0e3").remaining);
    }

    @Test public void sharedGoalValidationIsPreservedForAllGoalStates() {
        for (String goal : new String[]{"2000", "1500.25", "0.01", "2147483647", " +2e3 ",
                "", "0", "-1", "NaN", "Infinity", "2147483648", "1.001", "1e2147483647"}) {
            JsonObject member = member(goal);
            var targets = DailyNutritionTargets.forMember(member);
            var balance = DailyCalorieBalance.calculate(intake("1000"), exercise("300"), member);
            assertEquals(targets.available, balance.available);
            assertEquals(targets.calories, balance.goal);
            if (!targets.available) assertNull(balance.remaining);
        }
    }

    @Test public void allMissingDataIsUnavailableWithoutDefaults() {
        var balance = DailyCalorieBalance.calculate(null, null, null);
        assertUnavailable(balance);
        assertNull(balance.goal);
        assertNull(balance.intake);
        assertNull(balance.exerciseBurned);
    }

    @Test public void calculatingDoesNotMutateAnySourceObject() {
        JsonObject member = member(" +1500.25 ");
        JsonObject nutrition = intake("1000");
        JsonObject exercise = exercise("300");
        JsonObject originalMember = member.deepCopy();
        JsonObject originalNutrition = nutrition.deepCopy();
        JsonObject originalExercise = exercise.deepCopy();
        DailyCalorieBalance.calculate(nutrition, exercise, member);
        assertEquals(originalMember, member);
        assertEquals(originalNutrition, nutrition);
        assertEquals(originalExercise, exercise);
    }

    private static DailyCalorieBalance.Summary balance(String goal, String intake, String exercise) {
        return DailyCalorieBalance.calculate(intake(intake), exercise(exercise), member(goal));
    }

    private static JsonObject member(String calories) {
        JsonObject member = new JsonObject();
        member.addProperty("profileCompleted", true);
        member.addProperty("dailyCalorieGoal", calories);
        return member;
    }

    private static JsonObject intake(String calories) {
        JsonObject nutrition = new JsonObject();
        nutrition.addProperty("totalCalories", calories);
        return nutrition;
    }

    private static JsonObject exercise(String calories) {
        JsonObject exercise = new JsonObject();
        exercise.addProperty("totalCaloriesBurned", calories);
        return exercise;
    }

    private static void assertUnavailable(DailyCalorieBalance.Summary balance) {
        assertFalse(balance.available);
        assertNull(balance.remaining);
    }

    private static void assertDecimal(String expected, BigDecimal actual) {
        assertNotNull(actual);
        assertEquals(0, new BigDecimal(expected).compareTo(actual));
    }
}
