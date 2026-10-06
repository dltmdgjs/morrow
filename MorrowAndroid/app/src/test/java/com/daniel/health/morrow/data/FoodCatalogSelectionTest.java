package com.daniel.health.morrow.data;

import com.google.gson.JsonObject;
import org.junit.Test;
import static org.junit.Assert.*;

public final class FoodCatalogSelectionTest {
    @Test public void firstCatalogSelectionUsesExplicitBaseAmount() {
        var result = FoodCatalogSelection.selection(null, food(1, "g", "100"), "", false);
        assertEquals("100", result.amount);
        assertFalse(result.confirmationRequired);
        assertEquals("", result.notice);
    }

    @Test public void firstCatalogSelectionUsesProvidedServingWeightRatherThanNutritionBasis() {
        var result = FoodCatalogSelection.selection(null, servedFood(1, "g", "61.30"), "", false);
        assertEquals("61.3", result.amount);
        assertFalse(result.confirmationRequired);
        assertEquals("", result.notice);
    }

    @Test public void invalidOrUnavailableServingWeightFallsBackToPositiveNutritionBasis() {
        for (String invalid : new String[]{"", "0", "-1", "NaN", "Infinity", "not-a-number"}) {
            assertEquals("100", FoodCatalogSelection.defaultAmount(servedFood(1, "g", invalid)));
        }
        JsonObject missing = food(1, "g", "100");
        missing.add("servingWeight", com.google.gson.JsonNull.INSTANCE);
        assertEquals("100", FoodCatalogSelection.defaultAmount(missing));
        missing.add("servingWeight", new JsonObject());
        assertEquals("100", FoodCatalogSelection.defaultAmount(missing));
        missing.add("servingWeight", new com.google.gson.JsonArray());
        assertEquals("100", FoodCatalogSelection.defaultAmount(missing));
    }

    @Test public void providedVolumeUsesItsOwnNumericAmountWithoutMassConversion() {
        JsonObject drink = servedFood(1, "ml", "250.50");
        assertEquals("250.5", FoodCatalogSelection.defaultAmount(drink));
        assertEquals("ml", FoodCatalogSelection.unit(drink));
    }

    @Test public void unavailableServingAndNutritionBasisNeverInventOneHundred() {
        JsonObject missing = servedFood(1, "g", "0");
        missing.remove("baseAmount");
        assertEquals("", FoodCatalogSelection.defaultAmount(missing));
        missing.addProperty("baseAmount", "-100");
        assertEquals("", FoodCatalogSelection.defaultAmount(missing));
        assertEquals("", FoodCatalogSelection.defaultAmount(null));
    }

    @Test public void firstCatalogSelectionDoesNotReuseAManualQuantity() {
        var result = FoodCatalogSelection.selection(null, servedFood(1, "ml", "200"), "250.75", false);
        assertEquals("200", result.amount);
        assertFalse(result.notice.isEmpty());
    }

    @Test public void differentFoodUsesItsOwnServingEvenWithTheSameUnit() {
        var result = FoodCatalogSelection.selection(food(1, "g", "100"), servedFood(2, "g", "240.50"), "175.25", false);
        assertEquals("240.5", result.amount);
        assertTrue(result.notice.contains("기본 중량"));
    }

    @Test public void gramsToMillilitresNeverReusesTheOldNumber() {
        var result = FoodCatalogSelection.selection(food(1, "g", "100"), servedFood(2, "ml", "200"), "175.25", false);
        assertEquals("200", result.amount);
    }

    @Test public void changedSameIdUnitUsesProvidedServingRatherThanConvertingOldQuantity() {
        var result = FoodCatalogSelection.selection(food(1, "ml", "100"), servedFood(1, "g", "61.30"), "175.25", false);
        assertEquals("61.3", result.amount);
    }

    @Test public void unchangedCurrentSelectionPreservesExactEditedQuantity() {
        var result = FoodCatalogSelection.selection(food(1, "g", "100"), food(1, "g", "100.00"), "175.25", false);
        assertEquals("175.25", result.amount);
        assertFalse(result.confirmationRequired);
    }

    @Test public void unchangedCurrentSelectionDoesNotRefillAnExplicitlyEmptyQuantity() {
        var result = FoodCatalogSelection.selection(food(1, "g", "100"), food(1, "g", "100"), "", false);
        assertEquals("", result.amount);
    }

    @Test public void existingSnapshotRequiresConfirmationEvenForIdenticalIdAndUnit() {
        var result = FoodCatalogSelection.selection(food(1, "g", "100"), servedFood(1, "g", "150"), "175.25", true);
        assertTrue(result.confirmationRequired);
        assertEquals("150", result.amount);
    }

    @Test public void merelyPlanningAConfirmedSelectionDoesNotMutateTheOriginalData() {
        JsonObject previous = food(1, "ml", "100");
        JsonObject chosen = food(1, "g", "100");
        JsonObject expectedPrevious = previous.deepCopy(), expectedChosen = chosen.deepCopy();
        FoodCatalogSelection.selection(previous, chosen, "175.25", true);
        assertEquals(expectedPrevious, previous);
        assertEquals(expectedChosen, chosen);
    }

    @Test public void restoredCatalogUsesTheRecordsOriginalUnitNotTheCorrectedSearchUnit() {
        JsonObject record = record("175.25", "ml");
        JsonObject catalog = FoodCatalogSelection.fromRecord(record);
        assertEquals(1, Jsons.id(catalog));
        assertEquals("ml", FoodCatalogSelection.unit(catalog));
        assertFalse(catalog.has("baseAmount"));
        assertEquals("175.25", record.get("amount").getAsString());
    }

    @Test public void manualRecordHasNoRestoredCatalog() {
        JsonObject record = record("175.25", "g");
        record.remove("foodMasterId");
        assertNull(FoodCatalogSelection.fromRecord(record));
    }

    @Test public void sameNamesCanBeDistinguishedByBasisCaloriesAndMacros() {
        JsonObject one = food(1, "g", "100.00"), two = food(2, "g", "150.00");
        two.addProperty("calories", "230.50");
        two.addProperty("carbohydrate", "14.25");
        String first = FoodCatalogSelection.label(one), second = FoodCatalogSelection.label(two);
        assertNotEquals(first, second);
        assertTrue(first.contains("기준 100 g · 200 kcal"));
        assertTrue(second.contains("기준 150 g · 230.5 kcal"));
        assertTrue(second.contains("탄수화물 14.25 g · 단백질 10 g · 지방 5 g"));
    }

    @Test public void sameNamesAndCaloriesCanStillBeDistinguishedByMacros() {
        JsonObject one = food(1, "g", "100"), two = food(2, "g", "100");
        two.addProperty("protein", "11.75");
        assertNotEquals(FoodCatalogSelection.label(one), FoodCatalogSelection.label(two));
    }

    @Test public void missingNutritionIsNeverDisplayedAsZero() {
        JsonObject food = food(1, "g", "100");
        food.remove("carbohydrate");
        assertTrue(FoodCatalogSelection.label(food).contains("탄수화물 미확인 g"));
    }

    @Test public void confirmationSeparatesStoredPortionFromNewNutritionBasisAndUnit() {
        String message = FoodCatalogSelection.confirmation(record("175.25", "ml"), servedFood(1, "g", "61.30"));
        assertTrue(message.contains("기록된 양 175.25 ml"));
        assertTrue(message.contains("기준 100 g"));
        assertTrue(message.contains("기본 중량 61.3 g"));
        assertTrue(message.contains("다시 계산"));
        assertTrue(message.contains("취소하면 기존 기록"));
        assertTrue(message.contains("자동으로 변환하지"));
    }

    @Test public void internalCorrectionMetadataDoesNotProduceUserFacingAuditCopy() {
        JsonObject food = food(1, "g", "100");
        food.addProperty("sourceBaseUnit", "ml");
        food.addProperty("unitCorrected", true);
        String[] texts = {FoodCatalogSelection.label(food), FoodCatalogSelection.confirmation(record("175.25", "ml"), food)};
        for (String text : texts) {
            assertFalse(text.contains("단위 표기 보정"));
            assertFalse(text.contains("고형 음식"));
            assertFalse(text.contains("ml → g"));
        }
    }

    private static JsonObject servedFood(long id, String unit, String serving) {
        JsonObject result = food(id, unit, "100");
        result.addProperty("servingWeight", serving);
        return result;
    }

    private static JsonObject food(long id, String unit, String amount) {
        JsonObject food = new JsonObject();
        food.addProperty("id", id); food.addProperty("name", "같은 음식");
        food.addProperty("baseUnit", unit); food.addProperty("baseAmount", amount);
        food.addProperty("calories", "200.00"); food.addProperty("carbohydrate", "20.00");
        food.addProperty("protein", "10.00"); food.addProperty("fat", "5.00");
        return food;
    }

    private static JsonObject record(String amount, String unit) {
        JsonObject record = new JsonObject();
        record.addProperty("foodMasterId", 1); record.addProperty("foodName", "같은 음식");
        record.addProperty("amount", amount); record.addProperty("amountUnit", unit);
        record.addProperty("calories", 350); record.addProperty("carbohydrate", "35");
        record.addProperty("protein", "17.5"); record.addProperty("fat", "8.75");
        return record;
    }
}
