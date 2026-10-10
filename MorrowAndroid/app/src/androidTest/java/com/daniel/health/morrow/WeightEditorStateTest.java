package com.daniel.health.morrow;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.daniel.health.morrow.data.RecordPayloads;
import com.daniel.health.morrow.data.WeightScaleSeed;
import com.daniel.health.morrow.remote.ApiError;
import com.google.gson.JsonObject;
import java.math.BigDecimal;
import java.time.LocalDate;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

/**
 * Editor-only completion fixtures in the disposable e2e package. No activity, session,
 * gateway, or server is started, and startWeight is deliberately never called.
 */
@RunWith(AndroidJUnit4.class)
public final class WeightEditorStateTest {
    private static final int EPOCH = 7;

    @Before public void requireDisposableE2ePackage() {
        assertEquals("com.daniel.health.morrow.e2e",
                InstrumentationRegistry.getInstrumentation().getTargetContext().getPackageName());
        assertEquals("http://10.0.2.2:18090/", BuildConfig.API_BASE_URL);
        assertFalse(BuildConfig.MAPS_CONFIGURED);
    }

    @Test public void loadingContinuesUntilBothResponsesFinishThenSeedsPreviousRecord() {
        onMain(() -> {
            RecordActivity.Editor editor = editor(2);
            LocalDate previousDate = editor.date.minusDays(1);
            editor.weightPrevious = record(12, previousDate, "71.2");

            editor.weightReadFinished(EPOCH);
            assertTrue(editor.loadingWeight);
            assertFalse(editor.weightLoaded);
            assertEquals(1, editor.weightReadsRemaining);
            assertNull(editor.weightSeed);
            assertFalse(editor.weightConfirmed);

            editor.weightReadFinished(EPOCH);
            assertFalse(editor.loadingWeight);
            assertTrue(editor.weightLoaded);
            assertEquals(0, editor.weightReadsRemaining);
            assertEquals(WeightScaleSeed.Source.PREVIOUS_RECORD, editor.weightSeed.source);
            assertEquals(previousDate, editor.weightSeed.date);
            assertWeight("71.2", editor.selectedWeight());
            assertTrue(editor.weightConfirmed);
            assertFalse(editor.dirty);
        });
    }

    @Test public void selectedDayValueWinsOverPreviousAndCachedCurrentWithoutChangingWriteId() {
        onMain(() -> {
            RecordActivity.Editor editor = editor(2);
            editor.weightDay = record(22, editor.date, "72.3");
            editor.weightPrevious = record(12, editor.date.minusDays(1), "71.2");
            editor.weightCachedMember = member("73.4");

            complete(editor);

            assertEquals(WeightScaleSeed.Source.SELECTED_DAY, editor.weightSeed.source);
            assertWeight("72.3", editor.selectedWeight());
            assertTrue(editor.weightConfirmed);
            assertEquals("Looking up an existing day must not convert a new upsert into a moved edit", 0, editor.id);
        });
    }

    @Test public void lateResponsesNeverOverwriteAnExplicitlyAdjustedValue() {
        onMain(() -> {
            RecordActivity.Editor editor = editor(2);
            editor.weightTouched = true;
            editor.weightConfirmed = true;
            editor.dirty = true;
            editor.values.put("weight", "74.35");
            editor.weightDay = record(22, editor.date, "72.3");
            editor.weightPrevious = record(12, editor.date.minusDays(1), "71.2");

            complete(editor);

            assertEquals(WeightScaleSeed.Source.SELECTED_DAY, editor.weightSeed.source);
            assertEquals("74.35", editor.values.get("weight"));
            assertWeight("74.35", editor.selectedWeight());
            assertTrue(editor.weightConfirmed);
            assertTrue(editor.dirty);
            assertFalse(editor.loadingWeight);
        });
    }

    @Test public void completionDoesNotConfirmAnAlreadyTouchedUnconfirmedSelection() {
        onMain(() -> {
            RecordActivity.Editor editor = editor(2);
            editor.weightTouched = true;
            editor.weightConfirmed = false;
            editor.values.put("weight", "70.0");
            editor.weightPrevious = record(12, editor.date.minusDays(1), "71.2");

            complete(editor);

            assertEquals("70.0", editor.values.get("weight"));
            assertFalse(editor.weightConfirmed);
        });
    }

    @Test public void previousEpochCompletionsAndFailuresLeaveCurrentReadUnchanged() {
        onMain(() -> {
            RecordActivity.Editor editor = editor(2);
            editor.values.put("weight", "74.35");
            editor.weightTouched = true;
            editor.weightConfirmed = true;
            Integer revision = editor.changed.getValue();

            editor.weightReadFinished(EPOCH - 1);
            editor.weightReadFailed(EPOCH - 1, new ApiError(401, "AUTH_REQUIRED", "fixture"), true);

            assertEquals(2, editor.weightReadsRemaining);
            assertTrue(editor.loadingWeight);
            assertFalse(editor.weightLoaded);
            assertFalse(editor.unauthorized);
            assertEquals("", editor.weightLoadError);
            assertEquals("74.35", editor.values.get("weight"));
            assertTrue(editor.weightConfirmed);
            assertNull(editor.weightSeed);
            assertEquals(revision, editor.changed.getValue());
        });
    }

    @Test public void latest404IsAnOrdinaryEmptyHistoryAndLeavesStartingTickUnconfirmed() {
        onMain(() -> {
            RecordActivity.Editor editor = editor(2);

            editor.weightReadFailed(EPOCH, new ApiError(404, "NOT_FOUND", "fixture"), true);
            assertTrue(editor.loadingWeight);
            assertEquals(1, editor.weightReadsRemaining);
            assertEquals("", editor.weightLoadError);
            editor.weightReadFinished(EPOCH);

            assertFalse(editor.loadingWeight);
            assertTrue(editor.weightLoaded);
            assertFalse(editor.unauthorized);
            assertEquals("", editor.weightLoadError);
            assertEquals(WeightScaleSeed.Source.STARTING_TICK, editor.weightSeed.source);
            assertWeight("70.0", editor.selectedWeight());
            assertFalse(editor.weightConfirmed);
        });
    }

    @Test public void daily404StillReportsAnIncompleteRead() {
        onMain(() -> {
            RecordActivity.Editor editor = editor(2);

            editor.weightReadFailed(EPOCH, new ApiError(404, "NOT_FOUND", "fixture"), false);
            assertFalse(editor.weightLoadError.isEmpty());
            assertTrue(editor.loadingWeight);
            editor.weightReadFinished(EPOCH);

            assertFalse(editor.loadingWeight);
            assertTrue(editor.weightLoaded);
            assertFalse(editor.weightLoadError.isEmpty());
            assertFalse(editor.weightConfirmed);
        });
    }

    @Test public void ordinaryReadFailureShowsNoticeAndKeepsExplicitSelection() {
        onMain(() -> {
            RecordActivity.Editor editor = editor(2);
            editor.weightTouched = true;
            editor.weightConfirmed = true;
            editor.values.put("weight", "74.35");

            editor.weightReadFailed(EPOCH, new ApiError(503, "HTTP_ERROR", "fixture"), true);
            assertTrue(editor.loadingWeight);
            assertFalse(editor.weightLoadError.isEmpty());
            assertTrue(editor.weightLoadError.contains("선택한 값은 유지됩니다"));
            editor.weightReadFinished(EPOCH);

            assertFalse(editor.loadingWeight);
            assertFalse(editor.unauthorized);
            assertEquals("74.35", editor.values.get("weight"));
            assertTrue(editor.weightConfirmed);
            assertFalse(editor.weightLoadError.isEmpty());
        });
    }

    @Test public void unauthorizedReadSetsAuthenticationFlag() {
        onMain(() -> {
            RecordActivity.Editor editor = editor(1);

            editor.weightReadFailed(EPOCH, new ApiError(401, "AUTH_REQUIRED", "fixture"), true);

            assertTrue(editor.unauthorized);
            assertFalse(editor.loadingWeight);
            assertTrue(editor.weightLoaded);
            assertFalse(editor.weightLoadError.isEmpty());
            assertFalse(editor.weightConfirmed);
        });
    }

    @Test public void changingDateKeepsOriginalWeightAndOriginalEditId() {
        onMain(() -> {
            RecordActivity.Editor editor = editor(1);
            LocalDate originalDate = editor.date;
            editor.id = 42;
            editor.weightOriginal = record(42, originalDate, "71.25");
            editor.date = originalDate.minusDays(4);
            editor.weightReadDate = editor.date;
            editor.weightDay = record(81, editor.date, "72.3");
            editor.weightPrevious = record(12, editor.date.minusDays(1), "73.4");

            editor.weightReadFinished(EPOCH);

            assertEquals(42, editor.id);
            assertEquals(originalDate.minusDays(4), editor.date);
            assertEquals(WeightScaleSeed.Source.ORIGINAL_RECORD, editor.weightSeed.source);
            assertEquals(originalDate, editor.weightSeed.date);
            assertWeight("71.25", editor.selectedWeight());
            assertTrue(editor.weightConfirmed);
        });
    }

    @Test public void existingSecondDecimalStaysExactInSelectionAndSavePayload() {
        onMain(() -> {
            RecordActivity.Editor editor = editor(1);
            editor.id = 42;
            editor.weightOriginal = record(42, editor.date, "71.25");

            editor.weightReadFinished(EPOCH);

            assertEquals("71.25", editor.values.get("weight"));
            assertEquals(new BigDecimal("71.25"), editor.selectedWeight());
            assertEquals("71.25", WeightScaleSeed.display(editor.selectedWeight()));
            JsonObject payload = RecordPayloads.build("WEIGHT", editor.date, null, null, editor.values);
            assertEquals(new BigDecimal("71.25"), payload.get("weight").getAsBigDecimal());
            assertEquals(editor.date.toString(), payload.get("date").getAsString());
        });
    }

    private static RecordActivity.Editor editor(int responses) {
        RecordActivity.Editor editor = new RecordActivity.Editor();
        editor.initialized = true;
        editor.kind = "WEIGHT";
        editor.date = LocalDate.now();
        editor.weightReadDate = editor.date;
        editor.weightReadEpoch = EPOCH;
        editor.weightReadsRemaining = responses;
        editor.loadingWeight = true;
        return editor;
    }

    private static void complete(RecordActivity.Editor editor) {
        editor.weightReadFinished(EPOCH);
        editor.weightReadFinished(EPOCH);
    }

    private static JsonObject record(long id, LocalDate date, String weight) {
        JsonObject record = new JsonObject();
        record.addProperty("id", id);
        record.addProperty("date", date.toString());
        record.addProperty("weight", weight);
        return record;
    }

    private static JsonObject member(String currentWeight) {
        JsonObject member = new JsonObject();
        member.addProperty("currentWeight", currentWeight);
        return member;
    }

    private static void assertWeight(String expected, BigDecimal actual) {
        assertEquals(0, new BigDecimal(expected).compareTo(actual));
    }

    private static void onMain(Runnable assertions) {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(assertions);
    }
}
