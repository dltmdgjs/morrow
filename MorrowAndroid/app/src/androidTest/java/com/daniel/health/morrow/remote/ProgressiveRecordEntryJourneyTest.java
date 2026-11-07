package com.daniel.health.morrow.remote;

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
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.daniel.health.morrow.BuildConfig;
import com.daniel.health.morrow.PhotoMealFragment;
import com.daniel.health.morrow.RecordActivity;
import com.daniel.health.morrow.data.FoodPhotoImage;
import com.daniel.health.morrow.ui.FoodNutritionCard;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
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

/** Progressive editor stages with disposable pixels/session and localhost responses only.
 * No saved account, real photo, external AI, persistent record or database is accessed. */
@RunWith(AndroidJUnit4.class)
public final class ProgressiveRecordEntryJourneyTest {
    private Context context;
    private ActivityScenario<RecordActivity> host;
    private MockWebServer server;
    private MemoryStore store;
    private Field gatewayField;
    private HealthGateway previous, fixture;
    private final List<File> sources = new ArrayList<>();
    private final AtomicInteger searches = new AtomicInteger(), analyses = new AtomicInteger(), estimates = new AtomicInteger();
    private final AtomicInteger writes = new AtomicInteger(), unexpected = new AtomicInteger();
    private final AtomicInteger suggestedReads = new AtomicInteger();
    private final CountDownLatch suggestedResponse = new CountDownLatch(1);
    private volatile boolean allUnmatched;

    @Before public void isolateAllEditorRequests() throws Exception {
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("com.daniel.health.morrow.e2e", context.getPackageName());
        assertFalse(BuildConfig.MAPS_CONFIGURED);
        server = new MockWebServer(); server.setDispatcher(new Dispatcher() {
            @Override public MockResponse dispatch(RecordedRequest request) {
                String path = request.getRequestUrl().encodedPath();
                if ("GET".equals(request.getMethod()) && path.equals("/api/foods/7")) {
                    suggestedReads.incrementAndGet();
                    try { suggestedResponse.await(10, TimeUnit.SECONDS); }
                    catch (InterruptedException stopped) { Thread.currentThread().interrupt(); }
                    return json(food());
                }
                if ("GET".equals(request.getMethod()) && (path.equals("/api/foods/search") || path.equals("/api/exercises/search"))) {
                    searches.incrementAndGet();
                    if ("없는 항목".equals(request.getRequestUrl().queryParameter("keyword"))) return json("[]");
                    return json("[" + (path.equals("/api/foods/search") ? food() : exercise()) + "]");
                }
                if ("POST".equals(request.getMethod()) && path.equals("/api/members/17/exercises/estimate")) {
                    estimates.incrementAndGet(); JsonObject body = JsonParser.parseString(request.getBody().readUtf8()).getAsJsonObject();
                    JsonObject result = new JsonObject(); result.addProperty("exerciseMasterId", 9);
                    result.addProperty("durationMinutes", body.get("durationMinutes").getAsInt());
                    result.addProperty("estimatedCalories", body.get("durationMinutes").getAsInt() * 7);
                    result.addProperty("bodyWeightUsed", 70); return json(result.toString());
                }
                if ("POST".equals(request.getMethod()) && path.equals("/api/members/17/food-vision/analyze")) {
                    analyses.incrementAndGet();
                    return json(allUnmatched ? "{\"detections\":[{\"detectedName\":\"김치\",\"confidence\":\"HIGH\",\"candidates\":[]}]}"
                            : "{\"detections\":[{\"detectedName\":\"검사 밥\",\"confidence\":\"HIGH\",\"candidates\":[" + food() + "]}]}");
                }
                if ("POST".equals(request.getMethod()) || "PUT".equals(request.getMethod()) || "DELETE".equals(request.getMethod())) writes.incrementAndGet();
                unexpected.incrementAndGet(); return new MockResponse().setResponseCode(400).setBody("{}");
            }
        }); server.start(); assertEquals("localhost", server.url("/").host());
        store = new MemoryStore(); JsonObject member = new JsonObject(); member.addProperty("id", 17);
        member.addProperty("dailyCalorieGoal", 2000); member.addProperty("profileCompleted", true);
        store.replace(new SessionSnapshot("progressive-fixture", 17, "synthetic-access", "synthetic-refresh",
                System.currentTimeMillis() + 3600000, System.currentTimeMillis() + 7200000, member));
        fixture = new HealthGateway(server.url("/").toString(), true, store, new Handler(Looper.getMainLooper())::post);
        gatewayField = HealthGateway.class.getDeclaredField("instance"); gatewayField.setAccessible(true);
        onMain(() -> { try { previous = (HealthGateway) gatewayField.get(null); gatewayField.set(null, fixture); }
            catch (Exception failure) { throw new AssertionError(failure); } });
    }

    @After public void closeOnlyDisposableFixture() throws Exception {
        suggestedResponse.countDown();
        if (host != null) host.close();
        if (gatewayField != null) onMain(() -> { try { gatewayField.set(null, previous); }
            catch (Exception failure) { throw new AssertionError(failure); } });
        if (store != null) store.clear();
        for (File source : sources) if (source.isFile()) assertTrue(source.delete());
        if (server != null) server.shutdown();
        assertEquals("Progressive-stage checks must never save or delete records", 0, writes.get());
        assertEquals("Only localhost search, estimate and synthetic analysis are permitted", 0, unexpected.get());
    }

    @Test public void foodTypingAndResultsDoNotRevealQuantityNutritionOrSaveUntilSelection() {
        launch("FOOD"); assertSearchOnly("FOOD"); capture("synthetic-progressive-food-search.png");
        setText("record-input-query", "없는 항목"); await(() -> searches.get() == 1, "Empty search should complete"); assertSearchOnly("FOOD");
        setText("record-input-query", "밥"); await(() -> present("record-search-result-0"), "Typing should show food options");
        assertSearchOnly("FOOD"); clickTag("record-search-result-0");
        assertTrue(present("record-input-amount")); assertTrue(present("food-nutrition-preview")); assertTrue(present("record-save"));
        assertEquals("210", text("record-input-amount")); assertEquals("420 kcal", text(FoodNutritionCard.tag("calories", "amount")));
        capture("synthetic-progressive-food-selected.png");
    }

    @Test public void exerciseTypingAndResultsDoNotRevealMinutesEstimateOrSaveUntilSelection() {
        launch("EXERCISE"); assertSearchOnly("EXERCISE"); capture("synthetic-progressive-exercise-search.png");
        setText("record-input-query", "걷기"); await(() -> present("record-search-result-0"), "Typing should show activity options");
        assertSearchOnly("EXERCISE"); assertEquals(0, estimates.get()); clickTag("record-search-result-0");
        assertTrue(present("record-input-duration")); assertTrue(present("exercise-calorie-preview")); assertTrue(present("record-save"));
        setText("record-input-duration", "20"); await(() -> "140 kcal".equals(text("exercise-calorie-value")), "Selected activity should estimate automatically");
        capture("synthetic-progressive-exercise-selected.png");
    }

    @Test public void selectedFoodRemainsVisibleThroughFurtherQueryClearingAndRotation() {
        launch("FOOD"); chooseSearch("밥"); setText("record-input-amount", "60");
        setText("record-input-query", "다른 음식"); await(() -> present("record-search-result-0"), "Alternatives should not replace a selection");
        assertSelectedFood("60", "120 kcal"); setText("record-input-query", ""); assertSelectedFood("60", "120 kcal");
        int completed = searches.get(); host.recreate(); assertSelectedFood("60", "120 kcal");
        assertEquals("", text("record-input-query")); SystemClock.sleep(350); assertEquals(completed, searches.get());
    }

    @Test public void selectedExerciseRemainsVisibleThroughFurtherQueryClearingAndRotation() {
        launch("EXERCISE"); chooseSearch("걷기"); setText("record-input-duration", "20");
        await(() -> "140 kcal".equals(text("exercise-calorie-value")), "Estimate should be ready");
        setText("record-input-query", "다른 활동"); await(() -> present("record-search-result-0"), "New options should preserve selected activity");
        assertEquals("20", text("record-input-duration")); setText("record-input-query", ""); assertTrue(present("record-save"));
        int completed = searches.get(); host.recreate(); assertEquals("20", text("record-input-duration"));
        await(() -> "140 kcal".equals(text("exercise-calorie-value")), "Rotation should restore the retained estimate");
        assertEquals("", text("record-input-query")); SystemClock.sleep(350); assertEquals(completed, searches.get());
    }

    @Test public void manualMealAndExerciseFormsRemainUsableWithoutCatalogSelection() {
        launch("FOOD"); mode(2);
        for (String key : new String[]{"name", "amount", "calories", "carbohydrate", "protein", "fat"}) assertTrue(present("record-input-" + key));
        assertTrue(present("record-save")); setText("record-input-name", "직접 음식"); setText("record-input-amount", "120");
        host.recreate(); assertEquals("직접 음식", text("record-input-name")); assertEquals("120", text("record-input-amount"));
        host.close(); launch("EXERCISE"); mode(1);
        for (String key : new String[]{"name", "duration", "calories"}) assertTrue(present("record-input-" + key));
        assertTrue(present("record-save")); assertFalse(present("exercise-calorie-preview")); assertEquals(0, server.getRequestCount());
    }

    @Test public void existingCatalogRecordsRevealControlsWithoutReselectingOrReplacingTheirSnapshot() {
        JsonObject meal = new JsonObject(); meal.addProperty("id", 81); meal.addProperty("foodMasterId", 7);
        meal.addProperty("foodName", "기존 음식"); meal.addProperty("mealType", "LUNCH"); meal.addProperty("amount", 120);
        meal.addProperty("amountUnit", "g"); meal.addProperty("calories", 200); meal.addProperty("carbohydrate", 20);
        meal.addProperty("protein", 10); meal.addProperty("fat", 5); launchRecord("FOOD", meal);
        assertSelectedFood("120", "200 kcal"); host.recreate(); assertSelectedFood("120", "200 kcal");
        host.close(); JsonObject exercise = new JsonObject(); exercise.addProperty("id", 82); exercise.addProperty("exerciseMasterId", 9);
        exercise.addProperty("exerciseName", "기존 운동"); exercise.addProperty("duration", ""); exercise.addProperty("caloriesBurned", 140);
        launchRecord("EXERCISE", exercise); assertTrue(present("record-input-duration")); assertTrue(present("exercise-calorie-preview"));
        assertTrue(present("record-save")); host.recreate(); assertTrue(present("record-input-duration")); assertTrue(present("record-save"));
        assertEquals(0, server.getRequestCount());
    }

    @Test public void suggestedFoodRevealsQuantityAndSaveOnlyAfterItsCatalogWasSuccessfullyResolved() {
        host = ActivityScenario.launch(new Intent(context, RecordActivity.class).putExtra("type", "FOOD")
                .putExtra("date", "2026-10-01").putExtra("suggestedFoodMasterId", 7L)
                .putExtra("suggestedAmount", 75d).putExtra("suggestedUnit", "g"));
        await(() -> suggestedReads.get() == 1, "The suggested food should resolve through the synthetic catalog");
        assertSearchOnly("FOOD"); suggestedResponse.countDown();
        await(() -> present("record-input-amount"), "A confirmed catalog response should reveal quantity and save");
        assertSelectedFood("75", "150 kcal"); host.recreate(); assertSelectedFood("75", "150 kcal");
        assertEquals(1, suggestedReads.get());
    }

    @Test public void photoInitialStageContainsSourcesButNoAnalysisOrSaveAcrossRotation() {
        launch("FOOD"); mode(1); assertPhotoSourceOnly(); capture("synthetic-progressive-photo-empty.png");
        host.recreate(); assertPhotoSourceOnly(); assertEquals(0, server.getRequestCount());
    }

    @Test public void preparingGalleryAndCameraPhotosRevealsAnalysisButNotPrematureSave() throws Exception {
        launch("FOOD"); mode(1); File original = preparePhoto(false);
        assertTrue(original.exists()); assertTrue(present("photo-thumbnail")); assertTrue(present("photo-analyze")); assertFalse(present("photo-save"));
        capture("synthetic-progressive-photo-prepared.png"); host.recreate(); assertTrue(enabled("photo-analyze")); assertFalse(present("photo-save"));
        File capture = preparePhoto(true); assertFalse("Only the app-owned camera source is cleaned after preparation", capture.exists());
        assertTrue(original.exists()); assertTrue(enabled("photo-analyze")); assertFalse(present("photo-save")); assertEquals(0, server.getRequestCount());
    }

    @Test public void photoDefaultsRevealNutritionAndSaveButInvalidAmountKeepsSaveVisibleAndDisabled() throws Exception {
        launch("FOOD"); mode(1); preparePhoto(false); analyze(); await(() -> present("photo-review-item-0"), "Synthetic review should render");
        assertTrue(present("photo-save")); assertTrue(displayed("photo-nutrition-preview")); assertEquals(0, writes.get());
        assertFalse(present("photo-review-confirm-all"));
        assertEquals("420 kcal", text(FoodNutritionCard.tag("calories", "amount")));
        assertTrue(present("photo-save")); assertTrue(enabled("photo-save")); assertTrue(displayed("photo-nutrition-preview"));
        captureWidget("photo-review-card", "synthetic-progressive-photo-default-card.png");
        clickTag("photo-review-choose-0"); setText("photo-review-amount-0", "0");
        assertTrue("Fixing a quantity must not make the save action jump away", present("photo-save")); assertFalse(enabled("photo-save"));
        host.recreate(); assertTrue(present("photo-save")); assertFalse(enabled("photo-save")); assertEquals("0", text("photo-review-amount-0"));
        attemptDraftSave(); assertEquals(0, writes.get()); setText("photo-review-amount-0", "60");
        assertTrue(enabled("photo-save")); assertEquals("120 kcal", text(FoodNutritionCard.tag("calories", "amount")));
    }

    @Test public void replacingConfirmedPhotoResetsTheReviewStageWithoutDiscardingOriginals() throws Exception {
        launch("FOOD"); mode(1); File original = preparePhoto(false); analyze(); await(() -> present("photo-review-item-0"), "Review should render");
        assertTrue(enabled("photo-save")); File oldPrepared = preparedFile();
        // A replacement is destructive to this unsaved draft, so confirm the real UI prompt.
        File replacement = preparePhoto(false, true);
        assertNotEquals("The replacement must prepare a new image rather than reuse the previous button state", oldPrepared, preparedFile());
        assertFalse("Only the previous derived upload is disposed", oldPrepared.exists());
        assertTrue(original.exists()); assertTrue(replacement.exists()); assertTrue(enabled("photo-analyze"));
        assertFalse(present("photo-review-item-0")); assertFalse(present("photo-save")); assertFalse(present("photo-nutrition-preview"));
        host.recreate(); assertTrue(enabled("photo-analyze")); assertFalse(present("photo-save")); assertEquals(1, analyses.get());
    }

    @Test public void allUnmatchedPhotoFoodsRemainAnEmptyReviewWithoutSaveOrInventedNutrition() throws Exception {
        allUnmatched = true; launch("FOOD"); mode(1); preparePhoto(false); analyze();
        await(() -> present("photo-review-excluded"), "Excluded unmatched food should be explained without an empty save");
        assertFalse(present("photo-save")); assertFalse(present("photo-review-item-0")); assertFalse(displayed("photo-nutrition-preview"));
        attemptDraftSave(); host.recreate(); assertFalse(present("photo-save")); assertEquals(1, analyses.get()); assertEquals(0, writes.get());
    }

    private void launch(String kind) { host = ActivityScenario.launch(new Intent(context, RecordActivity.class).putExtra("type", kind).putExtra("date", "2026-10-01")); }
    private void launchRecord(String kind, JsonObject record) { host = ActivityScenario.launch(new Intent(context, RecordActivity.class)
            .putExtra("type", kind).putExtra("date", "2026-10-01").putExtra("record", record.toString())); }
    private void assertSearchOnly(String kind) {
        assertTrue(present("record-input-query")); assertFalse(present("record-save"));
        assertFalse(present(kind.equals("FOOD") ? "record-input-amount" : "record-input-duration"));
        assertFalse(present(kind.equals("FOOD") ? "food-nutrition-preview" : "exercise-calorie-preview"));
    }
    private void assertSelectedFood(String quantity, String calories) {
        assertTrue(present("record-input-amount")); assertTrue(present("food-nutrition-preview")); assertTrue(present("record-save"));
        assertEquals(quantity, text("record-input-amount")); assertEquals(calories, text(FoodNutritionCard.tag("calories", "amount")));
    }
    private void assertPhotoSourceOnly() {
        assertTrue(present("photo-source-gallery")); assertTrue(present("photo-source-camera"));
        for (String tag : new String[]{"photo-analyze", "photo-save", "photo-thumbnail", "photo-review-card", "photo-nutrition-preview", "record-save"}) assertFalse(tag, present(tag));
    }
    private void chooseSearch(String query) { setText("record-input-query", query); await(() -> present("record-search-result-0"), "Search should show selectable options"); clickTag("record-search-result-0"); }
    private void mode(int index) { host.onActivity(activity -> {
        ViewGroup modes = activity.getWindow().getDecorView().findViewWithTag("record-entry-mode"); assertTrue(modes.getChildAt(index).performClick());
    }); InstrumentationRegistry.getInstrumentation().waitForIdleSync(); }
    private void setText(String tag, String value) { host.onActivity(activity -> {
        EditText input = activity.getWindow().getDecorView().findViewWithTag(tag); assertNotNull(tag + " should be revealed", input); input.setText(value);
    }); }
    private String text(String tag) { AtomicReference<String> result = new AtomicReference<>(""); host.onActivity(activity -> {
        TextView view = activity.getWindow().getDecorView().findViewWithTag(tag); if (view != null) result.set(view.getText().toString());
    }); return result.get(); }
    private boolean present(String tag) { AtomicBoolean found = new AtomicBoolean(); host.onActivity(activity ->
            found.set(activity.getWindow().getDecorView().findViewWithTag(tag) != null)); return found.get(); }
    private boolean displayed(String tag) { AtomicBoolean shown = new AtomicBoolean(); host.onActivity(activity -> {
        View view = activity.getWindow().getDecorView().findViewWithTag(tag); shown.set(view != null && view.getVisibility() == View.VISIBLE);
    }); return shown.get(); }
    private boolean enabled(String tag) { AtomicBoolean enabled = new AtomicBoolean(); host.onActivity(activity -> {
        View view = activity.getWindow().getDecorView().findViewWithTag(tag); enabled.set(view != null && view.isEnabled());
    }); return enabled.get(); }
    private void clickTag(String tag) { onView(withTagValue(is((Object) tag))).perform(scrollTo(), click()); }
    private File preparePhoto(boolean camera) throws Exception { return preparePhoto(camera, false); }
    private File preparePhoto(boolean camera, boolean confirmReplacement) throws Exception {
        File oldPrepared = preparedFile();
        File source = camera ? FoodPhotoImage.createCapture(context.getCacheDir()) : File.createTempFile("progressive-synthetic-source-", ".png", context.getCacheDir());
        sources.add(source); Bitmap pixels = Bitmap.createBitmap(96, 64, Bitmap.Config.ARGB_8888); pixels.eraseColor(Color.rgb(90, 145, 190));
        try (FileOutputStream output = new FileOutputStream(source)) { assertTrue(pixels.compress(camera ? Bitmap.CompressFormat.JPEG : Bitmap.CompressFormat.PNG, 90, output)); }
        finally { pixels.recycle(); }
        host.onActivity(activity -> { try {
            Fragment photo = photo(activity);
            if (camera) { Field capture = draft(activity).getClass().getDeclaredField("capture"); capture.setAccessible(true); capture.set(draft(activity), source); }
            Method accept = PhotoMealFragment.class.getDeclaredMethod("acceptPhoto", Uri.class, File.class); accept.setAccessible(true);
            accept.invoke(photo, Uri.fromFile(source), camera ? source : null);
        } catch (Exception failure) { throw new AssertionError(failure); } });
        if (confirmReplacement) onView(withId(android.R.id.button1)).perform(click());
        await(() -> {
            File current = preparedFile();
            return enabled("photo-analyze") && current != null && !current.equals(oldPrepared);
        }, "A newly prepared synthetic image should reveal analysis without uploading"); return source;
    }
    private void analyze() {
        boolean needsAgreement = !HealthGateway.get(context).hasFoodPhotoConsent();
        boolean resetsReview = present("photo-review-card");
        clickTag("photo-analyze");
        if (needsAgreement || resetsReview) onView(withId(android.R.id.button1)).perform(click());
    }
    private void attemptDraftSave() { host.onActivity(activity -> { try {
        Object state = draft(activity); Method save = state.getClass().getDeclaredMethod("save", HealthGateway.class); save.setAccessible(true); save.invoke(state, fixture);
    } catch (Exception failure) { throw new AssertionError(failure); } }); }
    private static Fragment photo(RecordActivity activity) { Fragment photo = activity.getSupportFragmentManager().findFragmentByTag(PhotoMealFragment.TAG); assertNotNull(photo); return photo; }
    private static Object draft(RecordActivity activity) throws Exception { Field state = PhotoMealFragment.class.getDeclaredField("state"); state.setAccessible(true); return state.get(photo(activity)); }
    private File preparedFile() { AtomicReference<File> file = new AtomicReference<>(); host.onActivity(activity -> { try {
        Object state = draft(activity); Field prepared = state.getClass().getDeclaredField("prepared"); prepared.setAccessible(true);
        FoodPhotoImage.Prepared image = (FoodPhotoImage.Prepared) prepared.get(state); file.set(image == null ? null : image.file);
    } catch (Exception failure) { throw new AssertionError(failure); } }); return file.get(); }
    private void capture(String name) { captureWidget(null, name); }
    private void captureWidget(String tag, String name) { host.onActivity(activity -> {
        View root = activity.getWindow().getDecorView(), view = tag == null ? root : root.findViewWithTag(tag);
        assertNotNull(view); assertTrue(view.getWidth() > 0 && view.getHeight() > 0);
        Bitmap bitmap = Bitmap.createBitmap(view.getWidth(), view.getHeight(), Bitmap.Config.ARGB_8888);
        File directory = context.getExternalFilesDir(null); assertNotNull(directory);
        try (FileOutputStream output = new FileOutputStream(new File(directory, name))) { view.draw(new Canvas(bitmap)); assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)); }
        catch (Exception failure) { throw new AssertionError(failure); } finally { bitmap.recycle(); }
    }); }
    private static void await(BooleanSupplier condition, String message) { long end = SystemClock.uptimeMillis() + 10000;
        do { if (condition.getAsBoolean()) return; SystemClock.sleep(75); } while (SystemClock.uptimeMillis() < end); fail(message); }
    private static void onMain(Runnable action) { InstrumentationRegistry.getInstrumentation().runOnMainSync(action); }
    private static MockResponse json(String body) { return new MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json").setBody(body); }
    private static String food() { return "{\"id\":7,\"name\":\"검사 밥\",\"baseUnit\":\"g\",\"baseAmount\":100,\"servingWeight\":210,\"calories\":200,\"carbohydrate\":30,\"protein\":5,\"fat\":2,\"nutritionComplete\":true}"; }
    private static String exercise() { return "{\"id\":9,\"name\":\"검사 걷기\",\"met\":3.5}"; }
    private static final class MemoryStore implements SessionStore {
        private SessionSnapshot value;
        public synchronized SessionSnapshot current() { return value; }
        public synchronized void replace(SessionSnapshot next) { value = next; }
        public synchronized boolean replaceIfCurrent(SessionSnapshot expected, SessionSnapshot next) { if (value == null || !value.sameTokens(expected)) return false; value = next; return true; }
        public synchronized boolean clearIfCurrent(SessionSnapshot expected) { if (value == null || !value.sameTokens(expected)) return false; value = null; return true; }
        public synchronized SessionSnapshot clear() { SessionSnapshot old = value; value = null; return old; }
        public boolean lastClearWasPersistent() { return true; }
    }
}
