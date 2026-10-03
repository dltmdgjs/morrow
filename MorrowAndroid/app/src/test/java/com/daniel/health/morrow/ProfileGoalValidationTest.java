package com.daniel.health.morrow;

import com.google.gson.JsonObject;
import org.junit.Test;
import static org.junit.Assert.*;

/** Presentation contract only; calculation remains on the server. */
public final class ProfileGoalValidationTest {
    @Test public void completePlanCanBeReviewedWithoutClientRecalculation() {
        assertTrue(ProfileActivity.ProfileState.validPreview(plan()));
    }

    @Test public void missingOrFractionalCaloriesCannotBeAccepted() {
        JsonObject value = plan(); value.remove("dailyCalorieGoal");
        assertFalse(ProfileActivity.ProfileState.validPreview(value));
        value.addProperty("dailyCalorieGoal", 2240.5);
        assertFalse(ProfileActivity.ProfileState.validPreview(value));
    }

    @Test public void missingZeroNegativeOrNonFiniteNutrientsCannotBeAccepted() {
        for (String key : new String[]{"dailyCarbohydrateGoalGrams", "dailyProteinGoalGrams", "dailyFatGoalGrams"}) {
            JsonObject value = plan(); value.remove(key);
            assertFalse(ProfileActivity.ProfileState.validPreview(value));
            for (double invalid : new double[]{0, -1, Double.NaN, Double.POSITIVE_INFINITY}) {
                value.addProperty(key, invalid);
                assertFalse(ProfileActivity.ProfileState.validPreview(value));
            }
        }
    }

    @Test public void InconsistentNutrientEnergyAndUnknownModeAreRejected() {
        JsonObject value = plan(); value.addProperty("dailyProteinGoalGrams", 300);
        assertFalse(ProfileActivity.ProfileState.validPreview(value));
        value = plan(); value.addProperty("mode", "UNKNOWN");
        assertFalse(ProfileActivity.ProfileState.validPreview(value));
    }

    @Test public void explicitExclusionIsAValidResultWithoutFakeNumericGoals() {
        JsonObject value = new JsonObject(); value.addProperty("eligible", false);
        assertTrue(ProfileActivity.ProfileState.validPreview(value));
        assertFalse(ProfileActivity.ProfileState.eligible(value));
        assertFalse(ProfileActivity.ProfileState.validGoals(value));
        assertTrue(Double.isNaN(ProfileActivity.ProfileState.number(value, "dailyCalorieGoal")));
    }

    @Test public void periodIsAPlanRangeAndNeverZeroOrReversedWeeks() {
        JsonObject value = plan();
        assertEquals("약 7주", ProfileActivity.periodText(value));
        value.addProperty("estimatedWeeksMax", 9);
        assertEquals("약 7~9주", ProfileActivity.periodText(value));
        value.addProperty("estimatedWeeksMin", 0);
        assertEquals("기록 후 다시 확인", ProfileActivity.periodText(value));
        value.addProperty("estimatedWeeksMin", 10);
        assertEquals("기록 후 다시 확인", ProfileActivity.periodText(value));
    }

    @Test public void maintenanceAndReviewRequiredHaveNoInventedDeadline() {
        JsonObject value = plan(); value.addProperty("mode", "MAINTAIN");
        value.remove("estimatedWeeksMin"); value.remove("estimatedWeeksMax");
        assertEquals("체중 유지", ProfileActivity.periodText(value));
        value.addProperty("mode", "LOSE"); value.addProperty("periodStatus", "REVIEW_REQUIRED");
        assertEquals("기록 후 다시 확인", ProfileActivity.periodText(value));
    }

    private static JsonObject plan() {
        JsonObject value = new JsonObject();
        value.addProperty("eligible", true); value.addProperty("mode", "LOSE");
        value.addProperty("dailyCalorieGoal", 2240);
        value.addProperty("dailyCarbohydrateGoalGrams", 280);
        value.addProperty("dailyProteinGoalGrams", 112);
        value.addProperty("dailyFatGoalGrams", 74.7);
        value.addProperty("periodStatus", "ESTIMATED");
        value.addProperty("estimatedWeeksMin", 7); value.addProperty("estimatedWeeksMax", 7);
        return value;
    }
}
