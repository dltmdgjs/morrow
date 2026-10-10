package com.daniel.health.morrow;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.daniel.health.morrow.data.FoodCatalogSelection;
import com.daniel.health.morrow.data.RecordPayloads;
import com.google.gson.JsonObject;
import java.math.BigDecimal;
import java.time.LocalDate;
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

    @Test public void confirmedCorrectedSameIdUsesNewUnitAndRequiresFreshQuantity() {
        onMain(() -> {
            RecordActivity.Editor editor = existing("ml");
            JsonObject original = editor.foodOriginal.deepCopy();
            editor.chooseFood(food(1, "g"));
            assertEquals("g", FoodCatalogSelection.unit(editor.catalog));
            assertEquals("", editor.values.get("amount"));
            assertTrue(editor.foodCatalogReselected);
            assertTrue(editor.dirty);
            assertEquals(original, editor.foodOriginal);
            assertQuantityRequired(editor);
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
            assertEquals("", editor.values.get("amount"));
            editor.values.put("amount", "125.25");
            assertTrue(editor.recordPayload().get("useCurrentMaster").getAsBoolean());
        });
    }

    @Test public void differentFoodWithSameUnitDoesNotReuseQuantity() {
        onMain(() -> {
            RecordActivity.Editor editor = fresh();
            editor.chooseFood(food(1, "g"));
            assertEquals("100", editor.values.get("amount"));
            editor.values.put("amount", "120.05");
            editor.chooseFood(food(2, "g"));
            assertEquals("", editor.values.get("amount"));
            assertQuantityRequired(editor);
        });
    }

    @Test public void gToMlSelectionDoesNotReuseQuantityAndCreateNeverUsesEditFlag() {
        onMain(() -> {
            RecordActivity.Editor editor = fresh();
            editor.chooseFood(food(1, "g"));
            editor.values.put("amount", "120.05");
            editor.chooseFood(food(2, "ml"));
            assertEquals("ml", FoodCatalogSelection.unit(editor.catalog));
            assertEquals("", editor.values.get("amount"));
            editor.values.put("amount", "200.10");
            assertFalse(editor.recordPayload().has("useCurrentMaster"));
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
            assertEquals("100", editor.values.get("amount"));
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
        food.addProperty("calories", "200"); food.addProperty("carbohydrate", "20");
        food.addProperty("protein", "10"); food.addProperty("fat", "5");
        return food;
    }

    private static void assertQuantityRequired(RecordActivity.Editor editor) {
        try { editor.recordPayload(); fail("A new unit/food must require an explicit quantity"); }
        catch (RecordPayloads.Invalid expected) { assertEquals("amount", expected.field); }
    }

    private static void onMain(Runnable fixture) {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(fixture);
    }
}
