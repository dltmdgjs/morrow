package com.daniel.health.morrow;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.daniel.health.morrow.data.FoodCatalogSelection;
import com.daniel.health.morrow.data.FoodNutritionPreview.Preview;
import com.daniel.health.morrow.data.FoodNutritionPreview.Source;
import com.google.gson.JsonObject;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

/** Editor-only fixtures in the disposable package. No activity, session, gateway or server is started. */
@RunWith(AndroidJUnit4.class)
public final class FoodEditorStateTest {
    @Before public void requireDisposableE2ePackage() {
        assertEquals("com.daniel.health.morrow.e2e",
                InstrumentationRegistry.getInstrumentation().getTargetContext().getPackageName());
        assertEquals("http://10.0.2.2:18090/", BuildConfig.API_BASE_URL);
        assertFalse(BuildConfig.MAPS_CONFIGURED);
    }

    @Test public void existingMlRecordKeepsItsOriginalQuantityUnitAndSnapshotPayload() {
        onMain(() -> {
            RecordActivity.Editor editor = existing("ml");
            JsonObject body = editor.recordPayload();
            assertEquals("ml", FoodCatalogSelection.unit(editor.catalog));
            assertEquals(new BigDecimal("175.25"), body.get("amount").getAsBigDecimal());
            assertEquals(1, body.get("foodMasterId").getAsLong());
            assertFalse(body.has("useCurrentMaster"));
            assertFalse(editor.dirty);
        });
    }

    @Test public void inspectingOrCancellingSameIdReselectionLeavesStoredStateUntouched() {
        onMain(() -> {
            RecordActivity.Editor editor = existing("ml");
            JsonObject original = editor.foodOriginal.deepCopy(), previousCatalog = editor.catalog.deepCopy();
            Integer revision = editor.changed.getValue();
            assertTrue(editor.foodSelection(food(1, "g")).confirmationRequired);
            // A dismissed confirmation never calls chooseFood.
            assertEquals(previousCatalog, editor.catalog);
            assertEquals(original, editor.foodOriginal);
            assertEquals("175.25", editor.values.get("amount"));
            assertFalse(editor.foodCatalogReselected);
            assertFalse(editor.recordPayload().has("useCurrentMaster"));
            assertFalse(editor.dirty);
            assertEquals(revision, editor.changed.getValue());
        });
    }

    @Test public void confirmedSameIdUsesTheSelectedUnitAndItsOwnServingWeight() {
        onMain(() -> {
            RecordActivity.Editor editor = existing("ml");
            JsonObject original = editor.foodOriginal.deepCopy();
            editor.chooseFood(food(1, "g"));
            assertEquals("g", FoodCatalogSelection.unit(editor.catalog));
            assertEquals("150", editor.values.get("amount"));
            assertTrue(editor.foodCatalogReselected);
            assertTrue(editor.dirty);
            assertEquals(original, editor.foodOriginal);
            JsonObject defaultBody = editor.recordPayload();
            assertEquals(new BigDecimal("150"), defaultBody.get("amount").getAsBigDecimal());
            assertTrue(defaultBody.get("useCurrentMaster").getAsBoolean());
            editor.values.put("amount", "120.05");
            JsonObject body = editor.recordPayload();
            assertTrue(body.get("useCurrentMaster").getAsBoolean());
            assertEquals(new BigDecimal("120.05"), body.get("amount").getAsBigDecimal());
        });
    }

    @Test public void existingSameIdSameUnitStillRequiresExplicitCurrentBasisConfirmation() {
        onMain(() -> {
            RecordActivity.Editor editor = existing("g");
            assertTrue(editor.foodSelection(food(1, "g")).confirmationRequired);
            editor.chooseFood(food(1, "g"));
            assertEquals("150", editor.values.get("amount"));
            editor.values.put("amount", "125.25");
            assertTrue(editor.recordPayload().get("useCurrentMaster").getAsBoolean());
        });
    }

    @Test public void differentFoodWithSameUnitUsesItsOwnServingWeight() {
        onMain(() -> {
            RecordActivity.Editor editor = fresh();
            editor.chooseFood(food(1, "g"));
            assertEquals("150", editor.values.get("amount"));
            editor.values.put("amount", "120.05");
            editor.chooseFood(food(2, "g"));
            assertEquals("200", editor.values.get("amount"));
            assertEquals(new BigDecimal("200"), editor.recordPayload().get("amount").getAsBigDecimal());
            assertEquals(2, editor.recordPayload().get("foodMasterId").getAsLong());
        });
    }

    @Test public void gToMlSelectionUsesItsOwnServingWeightAndCreateNeverUsesEditFlag() {
        onMain(() -> {
            RecordActivity.Editor editor = fresh();
            editor.chooseFood(food(1, "g"));
            editor.values.put("amount", "120.05");
            editor.chooseFood(food(2, "ml"));
            assertEquals("ml", FoodCatalogSelection.unit(editor.catalog));
            assertEquals("200", editor.values.get("amount"));
            assertEquals(new BigDecimal("200"), editor.recordPayload().get("amount").getAsBigDecimal());
            editor.values.put("amount", "200.10");
            assertFalse(editor.recordPayload().has("useCurrentMaster"));

            RecordActivity.Editor sameId = fresh();
            sameId.chooseFood(food(1, "g"));
            sameId.values.put("amount", "120.05");
            JsonObject changedUnit = food(1, "ml");
            changedUnit.addProperty("servingWeight", "200");
            sameId.chooseFood(changedUnit);
            assertEquals("ml", FoodCatalogSelection.unit(sameId.catalog));
            assertEquals("200", sameId.values.get("amount"));
            assertEquals(new BigDecimal("200"), sameId.recordPayload().get("amount").getAsBigDecimal());
        });
    }

    @Test public void repeatedCurrentSelectionKeepsAnExplicitQuantity() {
        onMain(() -> {
            RecordActivity.Editor editor = existing("ml");
            editor.chooseFood(food(1, "g"));
            editor.values.put("amount", "120.05");
            assertFalse(editor.foodSelection(food(1, "g")).confirmationRequired);
            editor.chooseFood(food(1, "g"));
            assertEquals("120.05", editor.values.get("amount"));
            assertTrue(editor.recordPayload().get("useCurrentMaster").getAsBoolean());

            RecordActivity.Editor newRecord = fresh();
            newRecord.chooseFood(food(1, "g"));
            newRecord.values.put("amount", "120.05");
            newRecord.chooseFood(food(1, "g"));
            assertEquals("120.05", newRecord.values.get("amount"));
            assertFalse(newRecord.recordPayload().has("useCurrentMaster"));
        });
    }

    @Test public void switchingMlCatalogToManualClearsQuantityAndIncompatiblePortionNutrition() {
        onMain(() -> {
            RecordActivity.Editor editor = existing("ml");
            editor.changeMode(true);
            assertTrue(editor.manual);
            assertEquals("", editor.values.get("amount"));
            for (String key : new String[]{"calories", "carbohydrate", "protein", "fat"})
                assertEquals("", editor.values.get(key));
            assertTrue(editor.dirty);
            editor.changeMode(false);
            assertEquals("ml", FoodCatalogSelection.unit(editor.catalog));
            assertEquals("", editor.values.get("amount"));
            assertFalse(editor.foodCatalogReselected);
        });
    }

    @Test public void manualToCatalogDoesNotCarryGramsIntoAMillilitreSelection() {
        onMain(() -> {
            RecordActivity.Editor editor = fresh();
            editor.manual = true;
            editor.values.put("amount", "120.05");
            editor.changeMode(false);
            editor.chooseFood(food(1, "ml"));
            assertEquals("ml", FoodCatalogSelection.unit(editor.catalog));
            assertNotEquals("120.05", editor.values.get("amount"));
            assertEquals("150", editor.values.get("amount"));
        });
    }

    @Test public void firstCatalogSelectionUsesServingWeightRatherThanNutritionBaseAmount() {
        onMain(() -> {
            RecordActivity.Editor editor = fresh();
            editor.chooseFood(food(1, "g"));
            assertEquals("150", editor.values.get("amount"));
            assertEquals(new BigDecimal("150"), editor.recordPayload().get("amount").getAsBigDecimal());
            assertEquals("100", editor.catalog.get("baseAmount").getAsString());
        });
    }

    @Test public void missingOrNonpositiveServingWeightFallsBackToNutritionBaseAmount() {
        onMain(() -> {
            for (String servingWeight : new String[]{null, "0", "-10"}) {
                RecordActivity.Editor editor = fresh();
                JsonObject chosen = food(1, "g");
                if (servingWeight == null) chosen.remove("servingWeight");
                else chosen.addProperty("servingWeight", servingWeight);
                editor.chooseFood(chosen);
                assertEquals("100", editor.values.get("amount"));
                assertEquals(new BigDecimal("100"), editor.recordPayload().get("amount").getAsBigDecimal());
            }
        });
    }

    @Test public void selectedCatalogIsAnIndependentCopyOfTheDisplayedResult() {
        onMain(() -> {
            RecordActivity.Editor editor = fresh();
            JsonObject chosen = food(1, "g");
            editor.chooseFood(chosen);
            chosen.addProperty("baseUnit", "ml");
            assertEquals("g", FoodCatalogSelection.unit(editor.catalog));
        });
    }

    @Test public void snapshotPreviewKeepsRecordedBasisAndDoesNotChangeEditorOrPayload() {
        onMain(() -> {
            RecordActivity.Editor editor = existing("ml");
            JsonObject original = editor.foodOriginal.deepCopy();
            JsonObject payload = editor.recordPayload().deepCopy();
            Integer revision = editor.changed.getValue();
            Preview unchanged = editor.foodPreview(member());
            assertEquals(Source.SAVED_RECORD, unchanged.source);
            assertEquals(0, new BigDecimal("350").compareTo(unchanged.calories));
            assertEquals(payload, editor.recordPayload());
            editor.values.put("amount", "350.50");
            Preview doubled = editor.foodPreview(member());
            assertEquals(0, new BigDecimal("700").compareTo(doubled.calories));
            assertEquals(0, new BigDecimal("70").compareTo(doubled.carbohydrate));
            assertEquals(0, new BigDecimal("35").compareTo(doubled.protein));
            assertEquals(0, new BigDecimal("17.5").compareTo(doubled.fat));
            assertFalse(editor.recordPayload().has("useCurrentMaster"));
            editor.values.put("amount", "");
            Preview empty = editor.foodPreview(member());
            assertFalse(empty.quantityValid); assertNull(empty.calories);
            assertEquals(Source.SAVED_RECORD, empty.source);
            assertEquals("", editor.values.get("amount"));
            assertEquals(original, editor.foodOriginal);
            assertFalse(editor.dirty); assertFalse(editor.foodCatalogReselected);
            assertEquals(revision, editor.changed.getValue());
        });
    }

    @Test public void approvedCatalogPreviewUsesCurrentBasisButKeepsTheOriginalRecord() {
        onMain(() -> {
            RecordActivity.Editor editor = existing("ml");
            JsonObject original = editor.foodOriginal.deepCopy();
            editor.chooseFood(food(1, "g"));
            Preview selected = editor.foodPreview(member());
            assertEquals(Source.CATALOG, selected.source);
            assertEquals(0, new BigDecimal("300").compareTo(selected.calories));
            assertEquals(0, new BigDecimal("30").compareTo(selected.carbohydrate));
            assertEquals("150", editor.values.get("amount"));
            assertTrue(editor.recordPayload().get("useCurrentMaster").getAsBoolean());
            assertEquals(original, editor.foodOriginal);
        });
    }

    @Test public void manualPreviewMatchesWholePortionPayloadAndDoesNotMutateInput() {
        onMain(() -> {
            RecordActivity.Editor editor = fresh(); editor.manual = true;
            editor.values.put("name", "합성 직접 입력"); editor.values.put("amount", "150");
            editor.values.put("calories", "400"); editor.values.put("carbohydrate", "0");
            editor.values.put("protein", "25"); editor.values.put("fat", "5");
            Map<String, String> before = new LinkedHashMap<>(editor.values);
            JsonObject payload = editor.recordPayload().deepCopy();
            Preview preview = editor.foodPreview(member());
            assertEquals(Source.MANUAL, preview.source);
            assertEquals(0, payload.get("calories").getAsBigDecimal().compareTo(preview.calories));
            assertEquals(0, payload.get("carbohydrate").getAsBigDecimal().compareTo(preview.carbohydrate));
            assertEquals(0, payload.get("protein").getAsBigDecimal().compareTo(preview.protein));
            assertEquals(0, payload.get("fat").getAsBigDecimal().compareTo(preview.fat));
            assertEquals(before, editor.values); assertEquals(payload, editor.recordPayload());
            assertFalse(editor.dirty);
        });
    }

    private static RecordActivity.Editor fresh() {
        RecordActivity.Editor editor = new RecordActivity.Editor();
        editor.initialized = true; editor.kind = "FOOD"; editor.date = LocalDate.now();
        return editor;
    }

    private static RecordActivity.Editor existing(String unit) {
        RecordActivity.Editor editor = fresh();
        editor.id = 41; editor.foodOriginal = new JsonObject();
        editor.foodOriginal.addProperty("foodMasterId", 1);
        editor.foodOriginal.addProperty("foodName", "기존 음식");
        editor.foodOriginal.addProperty("amountUnit", unit);
        editor.foodOriginal.addProperty("amount", "175.25");
        editor.foodOriginal.addProperty("calories", 350);
        editor.foodOriginal.addProperty("carbohydrate", "35");
        editor.foodOriginal.addProperty("protein", "17.5");
        editor.foodOriginal.addProperty("fat", "8.75");
        editor.catalog = FoodCatalogSelection.fromRecord(editor.foodOriginal);
        editor.values.put("name", "기존 음식"); editor.values.put("amount", "175.25");
        editor.values.put("calories", "350"); editor.values.put("carbohydrate", "35");
        editor.values.put("protein", "17.5"); editor.values.put("fat", "8.75");
        return editor;
    }

    private static JsonObject food(long id, String unit) {
        JsonObject food = new JsonObject();
        food.addProperty("id", id); food.addProperty("name", "검색 음식");
        food.addProperty("baseUnit", unit); food.addProperty("baseAmount", "100");
        food.addProperty("servingWeight", id == 1 ? "150" : "200");
        food.addProperty("calories", "200"); food.addProperty("carbohydrate", "20");
        food.addProperty("protein", "10"); food.addProperty("fat", "5");
        return food;
    }

    private static JsonObject member() {
        JsonObject member = new JsonObject();
        member.addProperty("profileCompleted", true); member.addProperty("dailyCalorieGoal", "2000");
        return member;
    }

    private static void onMain(Runnable fixture) {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(fixture);
    }
}
