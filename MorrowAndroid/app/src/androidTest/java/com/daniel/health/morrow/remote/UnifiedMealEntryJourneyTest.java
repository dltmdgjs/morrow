package com.daniel.health.morrow.remote;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.Lifecycle;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;
import com.daniel.health.morrow.BuildConfig;
import com.daniel.health.morrow.LiveState;
import com.daniel.health.morrow.PhotoMealActivity;
import com.daniel.health.morrow.RecordActivity;
import com.daniel.health.morrow.data.FoodPhotoImage;
import com.daniel.health.morrow.data.FoodPhotoReview;
import com.daniel.health.morrow.ui.DesignUi.SegmentControl;
import com.daniel.health.morrow.ui.FoodNutritionCard;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import okhttp3.mockwebserver.Dispatcher;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.action.ViewActions.scrollTo;
import static androidx.test.espresso.matcher.ViewMatchers.withId;
import static androidx.test.espresso.matcher.ViewMatchers.withTagValue;
import static org.hamcrest.Matchers.is;
import static org.junit.Assert.*;

/** Same-screen meal entry using disposable pixels/session and localhost only, never the user's app. */
@RunWith(AndroidJUnit4.class)
public final class UnifiedMealEntryJourneyTest {
    private Context context;
    private ActivityScenario<RecordActivity> host;
    private MockWebServer server;
    private MemoryStore store;
    private Field instance;
    private HealthGateway previous;
    private final List<File> sources = new ArrayList<>();
    private final AtomicInteger analyses = new AtomicInteger(), writes = new AtomicInteger(), searches = new AtomicInteger(), unexpected = new AtomicInteger();
    private final AtomicReference<JsonObject> submitted = new AtomicReference<>();
    private final CountDownLatch analysisGate = new CountDownLatch(1), saveGate = new CountDownLatch(1);
    private volatile boolean delayedAnalysis, delayedSave, failSave;

    @Before public void isolateSessionAndAllRequests() throws Exception {
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("com.daniel.health.morrow.e2e", context.getPackageName());
        assertFalse(BuildConfig.MAPS_CONFIGURED);
        server = new MockWebServer(); server.setDispatcher(new Dispatcher() {
            @Override public MockResponse dispatch(RecordedRequest request) {
                String path = request.getRequestUrl().encodedPath();
                if ("GET".equals(request.getMethod()) && path.equals("/api/foods/search")
                        && "밥".equals(request.getRequestUrl().queryParameter("keyword"))) {
                    searches.incrementAndGet(); return json(200, "[" + candidate(7, "Synthetic rice", "g", 210) + "]");
                }
                if ("POST".equals(request.getMethod()) && path.equals("/api/members/17/food-vision/analyze")) {
                    analyses.incrementAndGet(); if (delayedAnalysis) gate(analysisGate);
                    return json(200, "{\"detections\":[{\"detectedName\":\"Synthetic rice\",\"confidence\":\"HIGH\",\"candidates\":["
                            + candidate(7, "Synthetic rice", "g", 210) + "]},{\"detectedName\":\"Synthetic soup\",\"confidence\":\"MEDIUM\",\"candidates\":["
                            + candidate(8, "Synthetic soup", "ml", 150) + "]},{\"detectedName\":\"김치\",\"confidence\":\"HIGH\",\"candidates\":[]}]}");
                }
                if ("POST".equals(request.getMethod()) && path.equals("/api/members/17/foods/from-master/batch")) {
                    writes.incrementAndGet(); JsonObject body = JsonParser.parseString(request.getBody().readUtf8()).getAsJsonObject();
                    submitted.set(body); if (delayedSave) gate(saveGate);
                    if (failSave) return json(500, "{}");
                    JsonArray records = new JsonArray();
                    for (int i = 0; i < body.getAsJsonArray("items").size(); i++) {
                        JsonObject record = new JsonObject(); record.addProperty("id", 700 + i);
                        record.add("foodMasterId", body.getAsJsonArray("items").get(i).getAsJsonObject().get("foodMasterId").deepCopy());
                        record.add("date", body.get("date")); record.add("mealType", body.get("mealType")); records.add(record);
                    }
                    return json(201, records.toString());
                }
                unexpected.incrementAndGet(); return json(400, "{}");
            }
        }); server.start(); assertEquals("localhost", server.url("/").host());
        store = new MemoryStore(); JsonObject member = new JsonObject(); member.addProperty("id", 17);
        member.addProperty("dailyCalorieGoal", 2000); member.addProperty("profileCompleted", true);
        store.replace(new SessionSnapshot("unified-meal-fixture", 17, "synthetic-access", "synthetic-refresh",
                System.currentTimeMillis() + 3600000, System.currentTimeMillis() + 7200000, member));
        HealthGateway fixture = new HealthGateway(server.url("/").toString(), true, store, new Handler(Looper.getMainLooper())::post);
        instance = HealthGateway.class.getDeclaredField("instance"); instance.setAccessible(true);
        onMain(() -> { try { previous = (HealthGateway) instance.get(null); instance.set(null, fixture); }
            catch (Exception failure) { throw new AssertionError(failure); } });
    }
    @After public void restoreOnlyDisposableFixture() throws Exception {
        analysisGate.countDown(); saveGate.countDown();
        if (host != null) host.close();
        if (instance != null) onMain(() -> { try { instance.set(null, previous); }
            catch (Exception failure) { throw new AssertionError(failure); } });
        if (store != null) store.clear();
        for (File source : sources) if (source.isFile()) assertTrue(source.delete());
        if (server != null) server.shutdown();
        assertEquals("No unrelated API may be called by this editor fixture", 0, unexpected.get());
    }

    @Test public void allThreeEntryModesStayInOneActivityWithOneFixedDateAndMealControl() {
        launch(false); AtomicReference<RecordActivity> initial = new AtomicReference<>();
        host.onActivity(activity -> initial.set(activity));
        assertModeLabels("검색", "사진", "직접 입력"); assertTrue(shown("record-input-query"));
        mode(1); assertTrue(shown("photo-source-gallery")); assertTrue(shown("photo-source-camera"));
        assertFalse(shown("record-input-query")); assertFalse(shown("record-save"));
        assertFixedDate("2026-10-01");
        assertFalse("Inline photo does not duplicate its parent's date caption", shown("photo-date-context"));
        assertEquals(1, taggedCount("record-date-context")); assertEquals(1, taggedCount("record-meal"));
        assertFalse("The old separate photo entry row is gone", shown("record-photo-entry"));
        mode(2); assertTrue(shown("record-input-name")); assertFalse(shown("photo-source-gallery"));
        mode(0); assertTrue(shown("record-input-query"));
        host.onActivity(activity -> assertSame("Mode changes cannot open another record screen", initial.get(), activity));
        assertNoPhotoActivity(); assertEquals(0, server.getRequestCount());
        mode(1); capture(null, "synthetic-unified-meal-photo-entry.png");
    }

    @Test public void searchSelectionAndEditedAmountSurvivePhotoRoundTripAndRotation() {
        launch(false); setInput("query", "밥");
        await(() -> shown("record-search-result-0"), "Live catalog result should appear");
        clickTag("record-search-result-0"); setInput("amount", "75");
        int reads = searches.get(); mode(1); mode(0);
        assertEquals("밥", textOf("record-input-query")); assertEquals("75", textOf("record-input-amount"));
        host.onActivity(activity -> {
            try { assertEquals(7, ((JsonObject) field(editor(activity), "catalog")).get("id").getAsInt()); }
            catch (Exception failure) { throw new AssertionError(failure); }
        });
        host.recreate(); assertEquals("밥", textOf("record-input-query")); assertEquals("75", textOf("record-input-amount"));
        assertEquals("A mode round trip must not repeat an already completed hidden search", reads, searches.get());
        assertEquals(0, analyses.get()); assertEquals(0, writes.get()); assertNoPhotoActivity();
    }

    @Test public void manualFoodAndNutrientsSurvivePhotoRoundTripAndRotation() {
        launch(false); mode(2);
        String[][] values = {{"name", "직접 입력 음식"}, {"amount", "140"}, {"calories", "280"},
                {"carbohydrate", "30"}, {"protein", "20"}, {"fat", "8"}};
        for (String[] value : values) setInput(value[0], value[1]);
        mode(1); mode(2); for (String[] value : values) assertEquals(value[1], textOf("record-input-" + value[0]));
        host.recreate(); for (String[] value : values) assertEquals(value[1], textOf("record-input-" + value[0]));
        assertEquals(0, server.getRequestCount()); assertNoPhotoActivity();
    }

    @Test public void enteringPhotoAndDecliningTransmissionNeverUploadsOrWrites() throws Exception {
        launch(false); mode(1); assertEquals(0, server.getRequestCount());
        File source = prepareSynthetic(); assertEquals(0, server.getRequestCount());
        clickTag("photo-analyze"); onView(withId(android.R.id.button2)).perform(click());
        assertEquals(0, analyses.get()); assertEquals(0, writes.get()); assertTrue(source.exists());
        mode(0); assertTrue(shown("record-input-query")); mode(1);
        assertTrue(shown("photo-thumbnail")); assertTrue(enabled("photo-analyze"));
        assertEquals(0, server.getRequestCount()); assertNoPhotoActivity();
    }

    @Test public void pendingGalleryResultSurvivesRotationAndIsConsumedAtFragmentStartWithoutAnUpload() throws Exception {
        launch(false); mode(1); File source = syntheticSource();
        markPickerPending(null); host.moveToState(Lifecycle.State.CREATED);
        dispatchPendingResult(0, new Intent().setData(Uri.fromFile(source)));
        host.onActivity(activity -> {
            try { Object state = draft(photo(activity)); assertNull(field(state, "prepared"));
                assertTrue("Gallery result is held until the fragment starts", (Boolean) field(state, "pickerPending")); }
            catch (Exception failure) { throw new AssertionError(failure); }
        });
        host.recreate(); host.moveToState(Lifecycle.State.RESUMED);
        await(() -> enabled("photo-analyze"), "The restored gallery result must prepare its image on fragment START");
        assertPickerReleased(); assertTrue(source.exists()); File prepared = preparedFile(); assertTrue(prepared.exists());
        assertNotEquals("Only a derived upload file is owned by the editor", source, prepared);
        host.recreate(); assertEquals(prepared, preparedFile()); assertTrue(source.exists());
        assertEquals(0, server.getRequestCount()); assertNoPhotoActivity();
    }

    @Test public void pendingCameraResultAfterRotationDecodesThenDeletesOnlyItsOwnedCapture() throws Exception {
        launch(false); mode(1); File source = FoodPhotoImage.createCapture(context.getCacheDir());
        sources.add(source); writeSyntheticPixels(source); markPickerPending(source);
        host.recreate(); assertTrue("An unfinished capture survives configuration change", source.exists());
        host.moveToState(Lifecycle.State.CREATED); dispatchPendingResult(1, new Intent());
        assertTrue("Camera capture must not be deleted before decoding the pending result", source.exists());
        host.moveToState(Lifecycle.State.RESUMED);
        await(() -> enabled("photo-analyze"), "The restored camera result must prepare its image on fragment START");
        assertPickerReleased(); assertFalse("Only the app-owned capture is cleaned after decoding", source.exists());
        File prepared = preparedFile(); assertTrue(prepared.exists());
        host.onActivity(activity -> {
            try { assertNull("Capture ownership is released after preparation", field(draft(photo(activity)), "capture")); }
            catch (Exception failure) { throw new AssertionError(failure); }
        });
        host.recreate(); assertEquals(prepared, preparedFile()); assertTrue(prepared.exists());
        assertEquals(0, server.getRequestCount()); assertNoPhotoActivity();
    }

    @Test public void fixedLaunchDateAndMealApplyToConfirmedPhotoBatchAndRefreshTheCaller() throws Exception {
        launch(true, "2026-10-02"); mode(1);
        meal(2); assertFixedDate("2026-10-02");
        File source = prepareSynthetic(); analyze();
        await(() -> shown("photo-review-item-1"), "Two foods should appear inside the existing editor");
        assertEquals(1, taggedCount("photo-review-card")); assertTrue(textOf("photo-review-excluded").contains("김치"));
        assertTrue("Complete database candidates are selected without another confirmation click", enabled("photo-save"));
        assertFalse(shown("photo-review-confirm-all"));
        assertTrue(enabled("photo-save")); assertEquals("720 kcal", textOf(FoodNutritionCard.tag("calories", "amount")));
        capture("photo-review-card", "synthetic-unified-meal-confirmed-card.png");
        File prepared = preparedFile(); saveWithConfirmation();
        await(() -> host.getState() == Lifecycle.State.DESTROYED, "Server-confirmed photo save should close the single editor");
        assertEquals(Activity.RESULT_OK, host.getResult().getResultCode());
        JsonObject body = submitted.get(); assertEquals("2026-10-02", body.get("date").getAsString());
        assertEquals("DINNER", body.get("mealType").getAsString()); assertEquals(2, body.getAsJsonArray("items").size());
        assertEquals(7, body.getAsJsonArray("items").get(0).getAsJsonObject().get("foodMasterId").getAsInt());
        assertEquals(1, analyses.get()); assertEquals(1, writes.get()); assertEquals(0, searches.get());
        assertTrue("Original image must remain unchanged", source.exists()); assertFalse(prepared.exists());
        assertEquals(17, store.current().memberId); assertNoPhotoActivity();
    }

    @Test public void photoReviewQuantityAndPreparedImageSurviveModeChangesAndRotationWithoutAnotherUpload() throws Exception {
        launch(false); mode(1); prepareSynthetic(); analyze();
        await(() -> shown("photo-review-item-0"), "Reviewed photo should render inline with a default selection");
        assertTrue(enabled("photo-save"));
        clickTag("photo-review-choose-0"); setText("photo-review-amount-0", "60");
        assertEquals("420 kcal", textOf(FoodNutritionCard.tag("calories", "amount"))); File prepared = preparedFile();
        mode(0); assertTrue(shown("record-input-query")); assertFalse(shown("photo-review-card"));
        host.recreate(); assertTrue(shown("record-input-query")); mode(1);
        assertEquals(prepared, preparedFile()); assertTrue(prepared.exists());
        assertEquals("60", textOf("photo-review-amount-0")); assertEquals("420 kcal", textOf(FoodNutritionCard.tag("calories", "amount")));
        host.recreate(); assertEquals(prepared, preparedFile()); assertEquals("60", textOf("photo-review-amount-0"));
        host.onActivity(activity -> {
            try { FoodPhotoReview review = (FoodPhotoReview) field(draft(photo(activity)), "review");
                assertTrue(review.ready()); assertEquals("60", review.items.get(0).amount); }
            catch (Exception failure) { throw new AssertionError(failure); }
        });
        assertEquals(1, analyses.get()); assertEquals(0, writes.get()); assertEquals(0, searches.get()); assertNoPhotoActivity();
    }

    @Test public void analyzingLocksModeAndMealWhileDateRemainsANoninteractiveCaption() throws Exception {
        delayedAnalysis = true; launch(false); mode(1); prepareSynthetic(); analyze();
        await(() -> analyses.get() == 1, "Only one synthetic analysis request should start");
        assertCommonControlsLocked(); assertFalse(enabled("photo-analyze"));
        host.onActivity(activity -> {
            ((ViewGroup) activity.getWindow().getDecorView().findViewWithTag("record-entry-mode")).getChildAt(0).performClick();
            ((ViewGroup) activity.getWindow().getDecorView().findViewWithTag("record-meal")).getChildAt(3).performClick();
            activity.getWindow().getDecorView().findViewWithTag("photo-analyze").performClick();
        });
        assertTrue(shown("photo-source-gallery")); assertEquals(1, selected("record-entry-mode"));
        assertEquals(0, selected("record-meal")); assertEquals(0, writes.get());
        analysisGate.countDown(); await(() -> shown("photo-review-item-0"), "Analysis should release the shared controls");
        assertFixedDate("2026-10-01"); assertTrue(enabled("record-entry-mode")); assertTrue(enabled("record-meal"));
        assertEquals(1, analyses.get()); assertNoPhotoActivity();
    }

    @Test public void savingLocksSharedControlsAndCannotSubmitTwice() throws Exception {
        delayedSave = true; launch(true); readyPhoto(); saveWithConfirmation();
        await(() -> writes.get() == 1, "One confirmed batch should be waiting for the mock response");
        assertCommonControlsLocked(); assertFalse(enabled("photo-save"));
        host.onActivity(activity -> {
            activity.getWindow().getDecorView().findViewWithTag("photo-save").performClick();
            ((ViewGroup) activity.getWindow().getDecorView().findViewWithTag("record-entry-mode")).getChildAt(2).performClick();
        });
        assertEquals(1, writes.get()); assertEquals(1, selected("record-entry-mode"));
        saveGate.countDown(); await(() -> host.getState() == Lifecycle.State.DESTROYED, "Confirmed single batch should finish");
        assertEquals(Activity.RESULT_OK, host.getResult().getResultCode()); assertEquals(1, writes.get()); assertNoPhotoActivity();
    }

    @Test public void uncertainWriteCannotEscapeIntoAnotherModeOrClaimASavedSuccess() throws Exception {
        failSave = true; launch(true); readyPhoto(); saveWithConfirmation();
        await(() -> shown("photo-error") && textOf("photo-error").contains("저장 결과"), "An ambiguous mock write should show uncertainty");
        assertCommonControlsLocked(); assertFalse(enabled("photo-save")); assertFalse(enabled("photo-analyze"));
        host.onActivity(activity -> {
            activity.getWindow().getDecorView().findViewWithTag("photo-save").performClick();
            ((ViewGroup) activity.getWindow().getDecorView().findViewWithTag("record-entry-mode")).getChildAt(0).performClick();
        });
        assertEquals(1, selected("record-entry-mode")); assertEquals(1, writes.get());
        // The close icon is in the fixed popup header, outside the scrolling form body.
        onView(withTagValue(is((Object) "record-back"))).perform(click());
        await(() -> host.getState() == Lifecycle.State.DESTROYED, "Close should return an uncertainty result for record refresh");
        assertEquals(Activity.RESULT_OK, host.getResult().getResultCode());
        Intent result = host.getResult().getResultData(); assertNotNull(result);
        assertTrue(result.getBooleanExtra("photoSaveUncertain", false)); assertEquals("2026-10-01", result.getStringExtra("photoRecordDate"));
        onMain(() -> { LiveState state = new LiveState(); state.recordSaved = true; state.recordChanged(false);
            assertFalse("Caller refresh must not turn an uncertain result into a saved banner", state.recordSaved); });
        assertEquals(1, writes.get()); assertNoPhotoActivity();
    }

    @Test public void existingMealEditAndExerciseStillHaveOnlyTheirOriginalTwoModes() {
        JsonObject existing = new JsonObject(); existing.addProperty("id", 81); existing.addProperty("foodName", "Existing fixture");
        existing.addProperty("mealType", "LUNCH"); existing.addProperty("amount", 120); existing.addProperty("foodMasterId", 7);
        existing.addProperty("amountUnit", "g"); existing.addProperty("calories", 200);
        existing.addProperty("carbohydrate", 20); existing.addProperty("protein", 10); existing.addProperty("fat", 5);
        host = ActivityScenario.launch(new Intent(context, RecordActivity.class).putExtra("type", "FOOD")
                .putExtra("date", "2026-10-01").putExtra("record", existing.toString()));
        assertEquals(2, optionCount()); assertFalse(shown("record-photo-entry"));
        assertFalse(shown("photo-source-gallery")); host.recreate(); assertEquals(2, optionCount());
        host.close(); host = ActivityScenario.launch(new Intent(context, RecordActivity.class).putExtra("type", "EXERCISE").putExtra("date", "2026-10-01"));
        assertEquals(2, optionCount()); assertFalse(shown("photo-source-gallery")); assertFalse(shown("record-photo-entry"));
        assertEquals(0, analyses.get()); assertEquals(0, writes.get()); assertNoPhotoActivity();
    }

    private void launch(boolean result) {
        launch(result, "2026-10-01");
    }
    private void launch(boolean result, String date) {
        Intent intent = new Intent(context, RecordActivity.class).putExtra("type", "FOOD").putExtra("date", date);
        host = result ? ActivityScenario.launchActivityForResult(intent) : ActivityScenario.launch(intent);
    }
    private void readyPhoto() throws Exception {
        mode(1); prepareSynthetic(); analyze(); await(() -> shown("photo-review-item-1"), "Photo should be reviewed inline");
        assertTrue("Default selections are immediately editable and save-ready", enabled("photo-save"));
    }
    private File prepareSynthetic() throws Exception {
        File source = syntheticSource();
        host.onActivity(activity -> {
            try { Fragment fragment = photo(activity); Method accept = fragment.getClass().getDeclaredMethod("acceptPhoto", Uri.class, File.class);
                accept.setAccessible(true); accept.invoke(fragment, Uri.fromFile(source), null); }
            catch (Exception failure) { throw new AssertionError(failure); }
        }); await(() -> enabled("photo-analyze"), "Synthetic photo should be prepared without any upload"); return source;
    }
    private File syntheticSource() throws Exception {
        File source = File.createTempFile("unified-synthetic-source-", ".png", context.getCacheDir()); sources.add(source);
        writeSyntheticPixels(source); return source;
    }
    private static void writeSyntheticPixels(File source) throws Exception {
        Bitmap pixels = Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888); pixels.eraseColor(Color.rgb(23, 110, 165));
        try (FileOutputStream output = new FileOutputStream(source)) { assertTrue(pixels.compress(Bitmap.CompressFormat.PNG, 100, output)); }
        finally { pixels.recycle(); }
    }
    private void markPickerPending(File capture) {
        host.onActivity(activity -> {
            try {
                Object state = draft(photo(activity)); declaredField(state, "pickerPending").setBoolean(state, true);
                if (capture != null) declaredField(state, "capture").set(state, capture);
                Method emit = state.getClass().getDeclaredMethod("emit"); emit.setAccessible(true); emit.invoke(state);
            } catch (Exception failure) { throw new AssertionError(failure); }
        });
    }
    private void dispatchPendingResult(int registrationIndex, Intent data) {
        host.onActivity(activity -> {
            try {
                Fragment fragment = photo(activity); Field who = Fragment.class.getDeclaredField("mWho"); who.setAccessible(true);
                String key = "fragment_" + who.get(fragment) + "_rq#" + registrationIndex;
                Object registry = activity.getActivityResultRegistry(); Map<?, ?> codes;
                try { codes = (Map<?, ?>) fieldInHierarchy(registry, "keyToRc"); }
                catch (NoSuchFieldException previousName) { codes = (Map<?, ?>) fieldInHierarchy(registry, "mKeyToRc"); }
                assertTrue("The retained fragment result launcher must remain registered: " + key, codes.containsKey(key));
                assertTrue("CREATED results must be queued without invoking a picker UI", activity.getActivityResultRegistry()
                        .dispatchResult(((Number) codes.get(key)).intValue(), Activity.RESULT_OK, data));
            } catch (Exception failure) { throw new AssertionError(failure); }
        });
    }
    private void assertPickerReleased() {
        host.onActivity(activity -> {
            try { assertFalse("Pending result must release the shared input lock", (Boolean) field(draft(photo(activity)), "pickerPending")); }
            catch (Exception failure) { throw new AssertionError(failure); }
        });
        assertTrue(enabled("record-entry-mode")); assertFixedDate("2026-10-01"); assertTrue(enabled("record-meal"));
    }
    private void analyze() {
        boolean needsAgreement = !HealthGateway.get(context).hasFoodPhotoConsent();
        boolean resetsReview = shown("photo-review-card");
        clickTag("photo-analyze");
        if (needsAgreement || resetsReview) onView(withId(android.R.id.button1)).perform(click());
    }
    private void saveWithConfirmation() { clickTag("photo-save"); onView(withId(android.R.id.button1)).perform(click()); }
    private void mode(int index) { option("record-entry-mode", index); }
    private void meal(int index) { option("record-meal", index); }
    private void option(String tag, int index) {
        host.onActivity(activity -> { ViewGroup options = activity.getWindow().getDecorView().findViewWithTag(tag);
            assertNotNull(options); assertTrue(options.isEnabled()); assertTrue(options.getChildAt(index).performClick()); });
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
    }
    private int selected(String tag) { AtomicInteger selected = new AtomicInteger();
        host.onActivity(activity -> selected.set(((SegmentControl) activity.getWindow().getDecorView().findViewWithTag(tag)).getSelectedIndex())); return selected.get(); }
    private int optionCount() { AtomicInteger count = new AtomicInteger();
        host.onActivity(activity -> count.set(((ViewGroup) activity.getWindow().getDecorView().findViewWithTag("record-entry-mode")).getChildCount())); return count.get(); }
    private void assertModeLabels(String... labels) {
        host.onActivity(activity -> { ViewGroup options = activity.getWindow().getDecorView().findViewWithTag("record-entry-mode");
            assertNotNull(options); assertEquals(labels.length, options.getChildCount());
            for (int i = 0; i < labels.length; i++) assertEquals(labels[i], ((TextView) options.getChildAt(i)).getText().toString()); });
    }
    private void assertCommonControlsLocked() {
        assertFixedDate("2026-10-01");
        for (String tag : new String[]{"record-entry-mode", "record-meal"}) assertFalse(tag + " must stay locked", enabled(tag));
        host.onActivity(activity -> {
            for (String tag : new String[]{"record-entry-mode", "record-meal"}) {
                ViewGroup control = activity.getWindow().getDecorView().findViewWithTag(tag);
                for (int i = 0; i < control.getChildCount(); i++) assertFalse(control.getChildAt(i).isEnabled());
            }
        });
    }
    private void assertFixedDate(String expected) {
        host.onActivity(activity -> {
            View root = activity.getWindow().getDecorView();
            assertNull("The editor no longer owns a date chooser", root.findViewWithTag("record-date"));
            assertNull("Neither photo mode nor its host may offer another date chooser", root.findViewWithTag("photo-date"));
            TextView caption = root.findViewWithTag("record-date-context");
            assertNotNull("The fixed date remains visible to avoid recording under an unnoticed date", caption);
            assertTrue(caption.isShown()); assertTrue(caption.getText().toString().contains(expected));
            assertFalse(caption.isClickable()); assertFalse(caption.isLongClickable());
            assertFalse("A date caption cannot open a calendar", caption.performClick());
            assertNull(root.findViewWithTag("record-calendar-confirm"));
        });
    }
    private void setInput(String key, String value) { setText("record-input-" + key, value); }
    private void setText(String tag, String value) { host.onActivity(activity -> {
        EditText input = activity.getWindow().getDecorView().findViewWithTag(tag); assertNotNull(input); input.setText(value); }); }
    private String textOf(String tag) { AtomicReference<String> text = new AtomicReference<>();
        host.onActivity(activity -> { TextView view = activity.getWindow().getDecorView().findViewWithTag(tag); assertNotNull(view); text.set(view.getText().toString()); }); return text.get(); }
    private boolean shown(String tag) { if (host.getState() == Lifecycle.State.DESTROYED) return false;
        AtomicBoolean shown = new AtomicBoolean(); host.onActivity(activity -> { View view = activity.getWindow().getDecorView().findViewWithTag(tag);
            shown.set(view != null && view.isShown()); }); return shown.get(); }
    private boolean enabled(String tag) { if (host.getState() == Lifecycle.State.DESTROYED) return false;
        AtomicBoolean enabled = new AtomicBoolean(); host.onActivity(activity -> { View view = activity.getWindow().getDecorView().findViewWithTag(tag);
            enabled.set(view != null && view.isShown() && view.isEnabled()); }); return enabled.get(); }
    private int taggedCount(String tag) { AtomicInteger count = new AtomicInteger();
        host.onActivity(activity -> count.set(count(activity.getWindow().getDecorView(), tag))); return count.get(); }
    private static int count(View view, String tag) { int count = tag.equals(view.getTag()) ? 1 : 0;
        if (view instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++) count += count(((ViewGroup) view).getChildAt(i), tag);
        return count; }
    private void clickTag(String tag) { onView(withTagValue(is((Object) tag))).perform(scrollTo(), click()); }
    private File preparedFile() { AtomicReference<File> file = new AtomicReference<>(); host.onActivity(activity -> {
        try { file.set(((FoodPhotoImage.Prepared) field(draft(photo(activity)), "prepared")).file); }
        catch (Exception failure) { throw new AssertionError(failure); } }); return file.get(); }
    private void capture(String tag, String name) { host.onActivity(activity -> {
        View root = activity.getWindow().getDecorView(); View widget = tag == null ? root : root.findViewWithTag(tag);
        assertNotNull(widget); assertTrue(widget.getWidth() > 0 && widget.getHeight() > 0);
        Bitmap pixels = Bitmap.createBitmap(widget.getWidth(), widget.getHeight(), Bitmap.Config.ARGB_8888);
        File directory = context.getExternalFilesDir(null); assertNotNull(directory);
        try (FileOutputStream output = new FileOutputStream(new File(directory, name))) {
            widget.draw(new Canvas(pixels)); assertTrue(pixels.compress(Bitmap.CompressFormat.PNG, 100, output));
        } catch (Exception failure) { throw new AssertionError(failure); } finally { pixels.recycle(); }
    }); }
    private static Fragment photo(RecordActivity activity) { Fragment fragment = activity.getSupportFragmentManager().findFragmentByTag("photo-meal");
        assertNotNull("A stable child fragment must host the inline photo draft", fragment); return fragment; }
    private static Object draft(Fragment fragment) throws Exception { return field(fragment, "state"); }
    private static Object editor(RecordActivity activity) throws Exception { return field(activity, "state"); }
    private static Object field(Object owner, String name) throws Exception { return declaredField(owner, name).get(owner); }
    private static Field declaredField(Object owner, String name) throws Exception { Field field = owner.getClass().getDeclaredField(name); field.setAccessible(true); return field; }
    private static Object fieldInHierarchy(Object owner, String name) throws Exception {
        Class<?> type = owner.getClass();
        while (type != null) {
            try { Field field = type.getDeclaredField(name); field.setAccessible(true); return field.get(owner); }
            catch (NoSuchFieldException absent) { type = type.getSuperclass(); }
        }
        throw new NoSuchFieldException(name);
    }
    private static void assertNoPhotoActivity() { onMain(() -> {
        for (Stage stage : new Stage[]{Stage.CREATED, Stage.STARTED, Stage.RESUMED, Stage.PAUSED, Stage.STOPPED})
            for (Activity activity : ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(stage))
                assertFalse("The unified editor must not launch a PhotoMealActivity", activity instanceof PhotoMealActivity);
    }); }
    private static void await(BooleanSupplier condition, String message) { long end = SystemClock.uptimeMillis() + 10000;
        do { if (condition.getAsBoolean()) return; SystemClock.sleep(75); } while (SystemClock.uptimeMillis() < end); fail(message); }
    private static void gate(CountDownLatch gate) { try { gate.await(15, TimeUnit.SECONDS); }
        catch (InterruptedException stopped) { Thread.currentThread().interrupt(); } }
    private static void onMain(Runnable action) { InstrumentationRegistry.getInstrumentation().runOnMainSync(action); }
    private static MockResponse json(int status, String body) { return new MockResponse().setResponseCode(status).setHeader("Content-Type", "application/json").setBody(body); }
    private static String candidate(int id, String name, String unit, int serving) {
        return "{\"id\":" + id + ",\"name\":\"" + name + "\",\"baseUnit\":\"" + unit + "\",\"baseAmount\":100,\"servingWeight\":" + serving
                + ",\"calories\":200,\"carbohydrate\":30,\"protein\":5,\"fat\":2,\"nutritionComplete\":true}";
    }
    private static final class MemoryStore implements SessionStore {
        private SessionSnapshot value;
        public synchronized SessionSnapshot current() { return value; }
        public synchronized void replace(SessionSnapshot next) { value = next; }
        public synchronized boolean replaceIfCurrent(SessionSnapshot expected, SessionSnapshot next) {
            if (value == null || !value.sameTokens(expected)) return false; value = next; return true; }
        public synchronized boolean clearIfCurrent(SessionSnapshot expected) { if (value == null || !value.sameTokens(expected)) return false; value = null; return true; }
        public synchronized SessionSnapshot clear() { SessionSnapshot old = value; value = null; return old; }
        public boolean lastClearWasPersistent() { return true; }
    }
}
