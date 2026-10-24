package com.daniel.health.morrow;

import android.content.Intent;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.daniel.health.morrow.data.RecordSaveEvent;
import com.daniel.health.morrow.remote.ApiError;
import com.daniel.health.morrow.remote.HealthGateway;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.time.LocalDate;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

/** Isolated completion fixtures; never launches an account, gateway, server or record request. */
@RunWith(AndroidJUnit4.class)
public final class RecordSaveEventEditorTest {
    private static final LocalDate DAY = LocalDate.of(2026, 10, 24);

    @Before public void requireDisposablePackage() {
        assertEquals("com.daniel.health.morrow.e2e",
                InstrumentationRegistry.getInstrumentation().getTargetContext().getPackageName());
        assertFalse(BuildConfig.MAPS_CONFIGURED);
    }

    @Test public void newSaveReturnsOneRetainedEventAndDuplicateCallbackCannotReplaceIt() {
        onMain(() -> {
            RecordActivity.Editor editor = editor("FOOD");
            HealthGateway.Callback<JsonObject> callback = editor.saveCallback();
            callback.onSuccess(record(31, DAY));
            assertTrue(editor.done); assertFalse(editor.busy); assertNotNull(editor.saveEvent);
            String event = editor.saveEvent.toJson(); Integer revision = editor.changed.getValue();
            assertTrue(event.contains("CREATED"));
            Intent first = editor.resultIntent(); assertNotNull(first);
            assertEquals(event, first.getStringExtra(RecordSaveEvent.RESULT_EXTRA));
            assertNotNull(RecordSaveEvent.fromJson(first.getStringExtra(RecordSaveEvent.RESULT_EXTRA)));
            callback.onSuccess(record(32, DAY));
            assertEquals(event, editor.saveEvent.toJson());
            assertEquals(event, editor.resultIntent().getStringExtra(RecordSaveEvent.RESULT_EXTRA));
            assertEquals(revision, editor.changed.getValue());
        });
    }

    @Test public void capturedDateAndOperationDoNotFollowLaterEditorChanges() {
        onMain(() -> {
            RecordActivity.Editor editor = editor("EXERCISE");
            HealthGateway.Callback<JsonObject> callback = editor.saveCallback();
            editor.date = DAY.minusDays(3); editor.id = 99;
            callback.onSuccess(record(31, DAY));
            String event = editor.saveEvent.toJson();
            assertTrue(event.contains(DAY.toString())); assertTrue(event.contains("CREATED"));
            assertFalse(event.contains(editor.date.toString()));
        });
    }

    @Test public void editAndKnownSameDayWeightUpsertAreUpdates() {
        onMain(() -> {
            RecordActivity.Editor food = editor("FOOD"); food.id = 12;
            food.saveCallback().onSuccess(record(12, DAY));
            assertTrue(food.saveEvent.toJson().contains("UPDATED"));
            RecordActivity.Editor weight = editor("WEIGHT"); weight.weightDay = record(41, DAY);
            weight.saveCallback().onSuccess(record(41, DAY));
            assertTrue(weight.saveEvent.toJson().contains("UPDATED"));
            RecordActivity.Editor previous = editor("WEIGHT"); previous.weightDay = record(41, DAY.minusDays(1));
            previous.saveCallback().onSuccess(record(42, DAY));
            assertTrue(previous.saveEvent.toJson().contains("CREATED"));
        });
    }

    @Test public void deleteStillFinishesForRefreshButCarriesNoSaveEvent() {
        onMain(() -> {
            RecordActivity.Editor editor = editor("FOOD");
            editor.saveEvent = RecordSaveEvent.confirmed("FOOD", "CREATED", DAY, null);
            editor.deleteCallback().onSuccess(null);
            assertTrue(editor.done); assertFalse(editor.busy);
            assertNull(editor.saveEvent); assertNull(editor.resultIntent());
        });
    }

    @Test public void failedOrExpiredSaveNeverProducesSuccessEvent() {
        onMain(() -> {
            RecordActivity.Editor failed = editor("FOOD");
            failed.saveCallback().onError(new ApiError(422, "INVALID", "확인해주세요."));
            assertFalse(failed.done); assertNull(failed.saveEvent); assertNull(failed.resultIntent());
            RecordActivity.Editor expired = editor("WEIGHT"); expired.resultSessionValidity = () -> false;
            expired.saveCallback().onSuccess(record(7, DAY));
            assertTrue(expired.unauthorized); assertFalse(expired.done); assertNull(expired.saveEvent);
            RecordActivity.Editor deleted = editor("EXERCISE"); deleted.resultSessionValidity = () -> false;
            deleted.deleteCallback().onSuccess(null);
            assertTrue(deleted.unauthorized); assertFalse(deleted.done); assertNull(deleted.saveEvent);
        });
    }

    @Test public void malformedSuccessStillRefreshesButNeverClaimsAConfirmedSave() {
        onMain(() -> {
            for (int invalid = 0; invalid < 7; invalid++) {
                RecordActivity.Editor editor = editor(invalid == 3 ? "EXERCISE" : invalid == 4 ? "WEIGHT" : "FOOD");
                JsonObject response = record(41, DAY);
                if (invalid == 0) response = null;
                if (invalid == 1) response.addProperty("id", 0);
                if (invalid == 2) response.addProperty("date", DAY.minusDays(1).toString());
                if (invalid == 3) response.remove("exerciseName");
                if (invalid == 4) response.addProperty("weight", 0);
                if (invalid == 5) response.addProperty("mealType", "DINNER");
                if (invalid == 6) editor.id = 40;
                editor.saveCallback().onSuccess(response);
                assertTrue(editor.done); assertTrue(editor.saveResponseUncertain); assertNull(editor.saveEvent);
                Intent result = editor.resultIntent(); assertNotNull(result);
                assertTrue(result.getBooleanExtra("recordSaveUncertain", false));
                assertEquals(DAY.toString(), result.getStringExtra("recordDate"));
                assertFalse(result.hasExtra(RecordSaveEvent.RESULT_EXTRA));
            }
        });
    }

    @Test public void confirmedSaveCopiesOnlyFeedbackAndRetainsItAcrossLaterResponseChanges() {
        onMain(() -> {
            RecordActivity.Editor editor = editor("FOOD"); JsonObject response = record(31, DAY);
            JsonObject metadata = feedback("FIRST_DAILY"); metadata.addProperty("unrelated", "must not leave editor");
            response.add("recordFeedback", metadata); editor.saveCallback().onSuccess(response);
            assertNotNull(editor.saveEvent); assertNotNull(editor.saveEvent.recordFeedback);
            assertEquals("FIRST_DAILY", editor.saveEvent.recordFeedback.get("kind").getAsString());
            assertFalse(editor.saveEvent.recordFeedback.has("unrelated"));
            String retained = editor.saveEvent.toJson(); metadata.addProperty("currentStreak", 99);
            assertEquals(retained, editor.saveEvent.toJson());
            assertFalse(editor.resultIntent().hasExtra("recordSaveUncertain"));
        });
    }

    @Test public void photoBatchRetainsOnlyFirstMetadataAfterEveryRowIsConfirmed() {
        onMain(() -> {
            PhotoMealFragment.Draft draft = new PhotoMealFragment.Draft();
            JsonArray rows = batch(); JsonObject feedback = feedback("FIRST_DAILY");
            rows.get(1).getAsJsonObject().add("recordFeedback", feedback);
            draft.completeSavedBatch(rows, 2, DAY, "LUNCH");
            assertTrue(draft.done); assertFalse(draft.writeUncertain);
            assertEquals(DAY, draft.savedDate); assertEquals(feedback, draft.recordFeedback);
            JsonObject retained = draft.recordFeedback.deepCopy(); feedback.addProperty("currentStreak", 99);
            assertEquals(retained, draft.recordFeedback);
            draft.completeSavedBatch(new JsonArray(), 2, DAY.minusDays(1), "DINNER");
            assertEquals(retained, draft.recordFeedback); assertEquals(DAY, draft.savedDate);
            draft.worker.shutdownNow();
        });
    }

    @Test public void partialWrongDateAndInvalidPhotoRowsKeepFeedbackEmpty() {
        onMain(() -> {
            for (int invalid = 0; invalid < 8; invalid++) {
                PhotoMealFragment.Draft draft = new PhotoMealFragment.Draft(); JsonArray rows = batch();
                rows.get(0).getAsJsonObject().add("recordFeedback", feedback("FIRST_DAILY"));
                if (invalid == 0) rows.remove(1);
                if (invalid == 1) rows.get(1).getAsJsonObject().addProperty("date", DAY.minusDays(1).toString());
                if (invalid == 2) rows.get(1).getAsJsonObject().addProperty("foodMasterId", 0);
                if (invalid == 3) rows.get(1).getAsJsonObject().addProperty("mealType", "DINNER");
                if (invalid == 4) rows.get(1).getAsJsonObject().remove("foodMasterId");
                if (invalid == 5) rows.get(1).getAsJsonObject().addProperty("id", 1.5);
                if (invalid == 6) rows.get(1).getAsJsonObject().addProperty("foodMasterId", 2.5);
                if (invalid == 7) rows.get(1).getAsJsonObject().addProperty("id", 101);
                draft.completeSavedBatch(rows, 2, DAY, "LUNCH");
                assertFalse("Invalid batch variant " + invalid + " must not be confirmed", draft.done); assertTrue(draft.writeUncertain);
                assertNull(draft.recordFeedback); assertNull(draft.savedDate); draft.worker.shutdownNow();
            }
        });
    }

    @Test public void legacyConfirmedPhotoBatchStaysSuccessfulWithoutInventedMetadata() {
        onMain(() -> {
            PhotoMealFragment.Draft draft = new PhotoMealFragment.Draft();
            draft.completeSavedBatch(batch(), 2, DAY, "LUNCH");
            assertTrue(draft.done); assertNull(draft.recordFeedback); assertEquals(DAY, draft.savedDate);
            RecordActivity.Editor host = editor("FOOD"); host.photoSaved(draft.savedDate);
            String first = host.saveEvent.toJson(); host.photoSaved(DAY.minusDays(1));
            assertEquals(first, host.saveEvent.toJson()); draft.worker.shutdownNow();
        });
    }

    @Test public void nestedWeightFeedbackWaitsForANewEstimateThenCanBeConsumedOnlyOnce() {
        onMain(() -> {
            RecordActivity.Editor editor = editor("EXERCISE"); editor.exercisePreviewSuccesses = 3;
            editor.exerciseSaveWeightRequired = true;
            RecordSaveEvent event = RecordSaveEvent.confirmed("WEIGHT", "CREATED", DAY, null);
            editor.nestedWeightResult(event, false, () -> true);
            assertFalse(editor.exerciseSaveWeightRequired);
            assertNull("An old READY snapshot cannot display the new child's result", editor.takeNestedWeightFeedback());
            editor.exercisePreviewSuccesses++;
            assertSame(event, editor.takeNestedWeightFeedback()); assertNull(editor.takeNestedWeightFeedback());
        });
    }

    @Test public void uncertainCancelledOrExpiredNestedWeightNeverClearsMissingWeightOrReplays() {
        onMain(() -> {
            RecordActivity.Editor editor = editor("EXERCISE"); editor.exerciseSaveWeightRequired = true;
            RecordSaveEvent event = RecordSaveEvent.confirmed("WEIGHT", "CREATED", DAY, null);
            editor.nestedWeightResult(event, true, () -> true);
            assertTrue(editor.exerciseSaveWeightRequired); editor.exercisePreviewSuccesses++;
            assertNull(editor.takeNestedWeightFeedback());
            editor.nestedWeightResult(null, false, () -> true);
            assertTrue(editor.exerciseSaveWeightRequired); assertNull(editor.takeNestedWeightFeedback());
            AtomicBoolean valid = new AtomicBoolean(true); editor.nestedWeightResult(event, false, valid::get);
            valid.set(false); editor.exercisePreviewSuccesses++;
            assertNull(editor.takeNestedWeightFeedback());
            editor.nestedWeightResult(event, false, () -> true); editor.clearNestedWeightFeedback();
            editor.exercisePreviewSuccesses++; assertNull(editor.takeNestedWeightFeedback());
        });
    }

    private static RecordActivity.Editor editor(String kind) {
        RecordActivity.Editor editor = new RecordActivity.Editor(); editor.kind = kind; editor.date = DAY;
        editor.busy = true; return editor;
    }
    private static JsonObject record(long id, LocalDate date) {
        JsonObject value = new JsonObject(); value.addProperty("id", id); value.addProperty("date", date.toString());
        value.addProperty("foodName", "확인 음식"); value.addProperty("mealType", "BREAKFAST");
        value.addProperty("exerciseName", "확인 운동"); value.addProperty("duration", 20); value.addProperty("weight", 70.5);
        return value;
    }
    private static JsonArray batch() {
        JsonArray rows = new JsonArray();
        for (int index = 0; index < 2; index++) {
            JsonObject row = record(101 + index, DAY); row.addProperty("foodMasterId", 201 + index);
            row.addProperty("mealType", "LUNCH"); rows.add(row);
        }
        return rows;
    }
    private static JsonObject feedback(String kind) {
        JsonObject value = new JsonObject(); value.addProperty("eventKey", "a0811cdd-a0c7-4605-bc07-446b9bde3a5f");
        value.addProperty("kind", kind); value.addProperty("recordDate", DAY.toString());
        value.addProperty("today", DAY.toString()); value.addProperty("currentStreak", 4); value.addProperty("firstEver", false);
        return value;
    }
    private static void onMain(Runnable action) { InstrumentationRegistry.getInstrumentation().runOnMainSync(action); }
}
