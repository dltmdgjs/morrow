package com.daniel.health.morrow.remote;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Canvas;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.widget.EditText;
import android.widget.TextView;
import androidx.lifecycle.Lifecycle;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.daniel.health.morrow.BuildConfig;
import com.daniel.health.morrow.PhotoMealActivity;
import com.daniel.health.morrow.data.FoodPhotoImage;
import com.daniel.health.morrow.data.FoodPhotoReview;
import com.daniel.health.morrow.ui.FoodNutritionCard;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.CountDownLatch;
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

/** Synthetic pixels, disposable package, memory session and localhost only. No real image/AI/user data. */
@RunWith(AndroidJUnit4.class)
public final class PhotoMealReviewJourneyTest {
    private Context context;
    private ActivityScenario<PhotoMealActivity> host;
    private MockWebServer server;
    private MemoryStore store;
    private Field instance;
    private HealthGateway previous;
    private final List<File> sources = new ArrayList<>();
    private final AtomicInteger analyses = new AtomicInteger(), writes = new AtomicInteger(), searches = new AtomicInteger(), unexpected = new AtomicInteger();
    private final AtomicReference<JsonObject> submitted = new AtomicReference<>();
    private final CountDownLatch analysisResponseGate = new CountDownLatch(1);
    private volatile boolean lowItem, unmatched, failSave, delayedAnalysis, failSearch;

    @Before public void isolatedLoopbackFixtureOnly() throws Exception {
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("com.daniel.health.morrow.e2e", context.getPackageName()); assertFalse(BuildConfig.MAPS_CONFIGURED);
        server = new MockWebServer(); server.setDispatcher(new Dispatcher() {
            @Override public MockResponse dispatch(RecordedRequest request) {
                String path = request.getRequestUrl().encodedPath();
                if ("POST".equals(request.getMethod()) && path.equals("/api/members/17/food-vision/analyze")) {
                    analyses.incrementAndGet();
                    if (delayedAnalysis) {
                        try { analysisResponseGate.await(10, TimeUnit.SECONDS); }
                        catch (InterruptedException stopped) { Thread.currentThread().interrupt(); }
                    }
                    MockResponse reply = json(200, detections());
                    return reply;
                }
                if ("POST".equals(request.getMethod()) && path.equals("/api/members/17/foods/from-master/batch")) {
                    writes.incrementAndGet(); submitted.set(JsonParser.parseString(request.getBody().readUtf8()).getAsJsonObject());
                    if (failSave) return json(500, "{}").setBodyDelay(500, TimeUnit.MILLISECONDS);
                    JsonArray response = new JsonArray(); JsonArray items = submitted.get().getAsJsonArray("items");
                    for (int i = 0; i < items.size(); i++) {
                        JsonObject record = new JsonObject(); record.addProperty("id", 700 + i);
                        record.addProperty("date", "2026-10-01"); record.addProperty("mealType", "LUNCH"); response.add(record);
                    }
                    return json(201, response.toString());
                }
                if ("GET".equals(request.getMethod()) && path.equals("/api/foods/search")) {
                    if (!"Synthetic soup".equals(request.getRequestUrl().queryParameter("keyword"))) {
                        unexpected.incrementAndGet(); return json(400, "{}");
                    }
                    searches.incrementAndGet();
                    if (failSearch) return json(500, "{}");
                    return json(200, "[" + candidate(8, "Synthetic soup", "ml", 150) + "]");
                }
                unexpected.incrementAndGet(); return json(400, "{}");
            }
        }); server.start();
        store = new MemoryStore(); store.replace(session("photo-review-synthetic", 17));
        HealthGateway fixture = new HealthGateway(server.url("/").toString(), true, store, new Handler(Looper.getMainLooper())::post);
        assertEquals("localhost", server.url("/").host());
        instance = HealthGateway.class.getDeclaredField("instance"); instance.setAccessible(true);
        onMain(() -> { try { previous = (HealthGateway) instance.get(null); instance.set(null, fixture); } catch (Exception failure) { throw new AssertionError(failure); } });
        host = ActivityScenario.launch(new Intent(context, PhotoMealActivity.class).putExtra("date", "2026-10-01").putExtra("mealType", "LUNCH"));
    }
    @After public void restoreDisposableFixtureOnly() throws Exception {
        analysisResponseGate.countDown();
        if (host != null) host.close();
        if (instance != null) onMain(() -> { try { instance.set(null, previous); } catch (Exception failure) { throw new AssertionError(failure); } });
        if (store != null) store.clear();
        for (File source : sources) { if (source != null && source.isFile()) assertTrue(source.delete()); }
        if (server != null) server.shutdown();
        assertEquals("No other endpoint is authorized in the photo fixture", 0, unexpected.get());
    }

    @Test public void declineSendsNothingThenLowNeedsExplicitChoiceAndEditedAmountsAreSavedOnce() throws Exception {
        lowItem = true; File source = prepareSynthetic(false);
        clickTag("photo-analyze"); onView(withId(android.R.id.button2)).perform(click());
        assertEquals(0, server.getRequestCount()); assertTrue(source.exists());
        analyzeWithConsent(); await(() -> hasTag("photo-review-item-1"), "Two detected items should be reviewed");
        assertEquals(1, analyses.get()); assertEquals(0, writes.get());
        assertEquals("210", textOf("photo-review-amount-0")); assertFalse(enabled("photo-save")); assertFalse(hasTag("photo-review-amount-1"));
        clickTag("photo-review-choose-1"); onView(withTagValue(is((Object) "choice-index-0"))).perform(click());
        assertEquals("150", textOf("photo-review-amount-1"));
        setAmount("photo-review-amount-0", "60"); assertTrue(enabled("photo-save"));
        assertEquals("420 kcal", textOf(FoodNutritionCard.tag("calories", "amount")));
        assertEquals("63 g", textOf(FoodNutritionCard.tag("carbohydrate", "amount")));
        assertEquals("10.5 g", textOf(FoodNutritionCard.tag("protein", "amount")));
        assertEquals("4.2 g", textOf(FoodNutritionCard.tag("fat", "amount")));
        assertEquals("하루 목표 2000 kcal · 목표 대비 21%", textOf(FoodNutritionCard.tag("calories", "comparison")));
        host.onActivity(activity -> {
            try {
                View bar = activity.getWindow().getDecorView().findViewWithTag(FoodNutritionCard.tag("calories", "bar"));
                Field fraction = bar.getClass().getDeclaredField("fillFraction"); fraction.setAccessible(true);
                assertEquals("The aggregate calorie gauge must show 21%", .21f, fraction.getFloat(bar), .0001f);
            } catch (Exception failure) { throw new AssertionError(failure); }
        });
        captureSyntheticWidget(null, "synthetic-photo-meal-review.png");
        captureSyntheticWidget("photo-nutrition-preview", "synthetic-photo-meal-nutrition.png");
        File prepared = preparedFile();
        clickTag("photo-save"); onView(withId(android.R.id.button1)).perform(click());
        await(() -> host.getState() == Lifecycle.State.DESTROYED, "Only a confirmed server save should finish the editor");
        assertEquals(1, writes.get()); JsonObject body = submitted.get();
        assertEquals("2026-10-01", body.get("date").getAsString()); assertEquals("LUNCH", body.get("mealType").getAsString());
        assertEquals(2, body.getAsJsonArray("items").size());
        assertEquals("60", body.getAsJsonArray("items").get(0).getAsJsonObject().get("amount").getAsString());
        assertEquals("150", body.getAsJsonArray("items").get(1).getAsJsonObject().get("amount").getAsString());
        assertEquals(2, body.getAsJsonArray("items").get(0).getAsJsonObject().size());
        assertTrue("Original source remains untouched", source.exists()); assertFalse("Owned upload is removed after permanent finish", prepared.exists());
        assertEquals("Existing fixture account stays authenticated", 17, store.current().memberId);
    }
    @Test public void retainedPhotoReviewAndQuantitySurviveRotationWithoutAnotherUpload() throws Exception {
        prepareSynthetic(false); analyzeWithConsent(); await(() -> hasTag("photo-review-item-0"), "Review should appear");
        setAmount("photo-review-amount-0", "75"); File before = preparedFile();
        host.recreate(); assertEquals("75", textOf("photo-review-amount-0")); assertEquals(before, preparedFile());
        assertTrue(before.exists()); assertTrue(hasTag("photo-thumbnail")); assertTrue(hasTag("photo-nutrition-preview"));
        assertEquals(1, analyses.get()); assertEquals(0, writes.get());
    }
    @Test public void cameraSourceSurvivesDecodeAndOnlyOwnedCopyIsThenRemoved() throws Exception {
        File capture = prepareSynthetic(true);
        assertFalse("Camera source should be deleted after the successful preparation, not before decode", capture.exists());
        assertTrue(preparedFile().exists()); assertTrue(hasTag("photo-thumbnail")); assertEquals(0, server.getRequestCount());
    }
    @Test public void pendingPickerSurvivesRotationAndBlocksDuplicateSourceLaunches() {
        host.onActivity(activity -> {
            try {
                Object draft = draft(activity); Field pending = draft.getClass().getDeclaredField("pickerPending"); pending.setAccessible(true); pending.setBoolean(draft, true);
                Method emit = draft.getClass().getDeclaredMethod("emit"); emit.setAccessible(true); emit.invoke(draft);
            } catch (Exception failure) { throw new AssertionError(failure); }
        });
        assertFalse(enabled("photo-source-gallery")); assertFalse(enabled("photo-source-camera"));
        host.recreate(); assertFalse(enabled("photo-source-gallery")); assertFalse(enabled("photo-source-camera"));
        host.onActivity(activity -> {
            activity.getWindow().getDecorView().findViewWithTag("photo-source-gallery").performClick();
            activity.getWindow().getDecorView().findViewWithTag("photo-source-camera").performClick();
            try {
                Object draft = draft(activity); Field capture = draft.getClass().getDeclaredField("capture"); capture.setAccessible(true); assertNull(capture.get(draft));
            } catch (Exception failure) { throw new AssertionError(failure); }
        }); assertEquals(0, server.getRequestCount()); assertEquals(Lifecycle.State.RESUMED, host.getState());
    }
    @Test public void unresolvedItemIsNotSilentlySkippedAndCanOnlyBeRemovedExplicitly() throws Exception {
        lowItem = true; prepareSynthetic(false); analyzeWithConsent(); await(() -> hasTag("photo-review-item-1"), "LOW item should be visible");
        assertFalse(enabled("photo-save")); assertEquals(0, writes.get());
        clickTag("photo-review-remove-1"); assertFalse(hasTag("photo-review-item-1")); assertTrue(enabled("photo-save")); assertEquals(0, writes.get());
    }
    @Test public void unmatchedDetectionCanBeResolvedOnlyByExplicitCatalogSearchAndSelection() throws Exception {
        lowItem = true; unmatched = true; prepareSynthetic(false); analyzeWithConsent();
        await(() -> hasTag("photo-review-item-1"), "Unmatched detected food should remain in the review");
        assertFalse(enabled("photo-save")); assertFalse(hasTag("photo-review-amount-1"));
        assertEquals(0, searches.get()); assertEquals(0, writes.get());
        clickTag("photo-review-choose-1");
        await(() -> searches.get() == 1, "An explicitly opened search should query its detected-name prefill once");
        await(() -> searchHasTag("photo-search-result-0"), "Catalog results must appear inside the unchanged search sheet");
        assertEquals("Synthetic soup", searchTextOf("photo-search-query"));
        assertFalse(searchHasTag("photo-search-submit"));
        assertFalse(enabled("photo-save")); assertEquals(0, writes.get());
        onView(withTagValue(is((Object) "photo-search-result-0"))).perform(scrollTo(), click());
        await(() -> hasTag("photo-review-amount-1"), "The selected catalog food should resolve the detection");
        assertEquals("150", textOf("photo-review-amount-1")); assertTrue(enabled("photo-save"));
        assertEquals(1, analyses.get()); assertEquals(1, searches.get()); assertEquals(0, writes.get());
    }
    @Test public void inlinePhotoSearchDebouncesTypingAndClosingCancelsPendingReadAcrossRotation() throws Exception {
        lowItem = true; unmatched = true; prepareSynthetic(false); analyzeWithConsent();
        await(() -> hasTag("photo-review-item-1"), "An unresolved photo item should be available");
        AtomicReference<View> originalInput = new AtomicReference<>();
        host.onActivity(activity -> {
            try {
                Object state = draft(activity); Field reviewField = state.getClass().getDeclaredField("review"); reviewField.setAccessible(true);
                FoodPhotoReview review = (FoodPhotoReview) reviewField.get(state);
                Method search = PhotoMealActivity.class.getDeclaredMethod("showSearch", FoodPhotoReview.Item.class); search.setAccessible(true);
                search.invoke(activity, review.items.get(1));
                EditText query = (EditText) searchDialog(activity).getWindow().getDecorView().findViewWithTag("photo-search-query");
                originalInput.set(query);
                query.setText("S"); query.setText("Sy"); query.setText("Synthetic soup");
                assertEquals("Typing must not synchronously issue an HTTP request", 0, searches.get());
            } catch (Exception failure) { throw new AssertionError(failure); }
        });
        await(() -> searchHasTag("photo-search-result-0"), "Only the last debounced query should render inline");
        assertEquals(1, searches.get()); assertEquals("Synthetic soup", searchTextOf("photo-search-query"));
        host.onActivity(activity -> {
            try {
                BottomSheetDialog dialog = searchDialog(activity);
                EditText query = (EditText) dialog.getWindow().getDecorView().findViewWithTag("photo-search-query");
                assertSame("Results must not recreate the input or move it into another dialog", originalInput.get(), query);
                query.setText(""); assertNull(dialog.getWindow().getDecorView().findViewWithTag("photo-search-result-0"));
                query.setText("Synthetic soup"); dialog.dismiss();
            } catch (Exception failure) { throw new AssertionError(failure); }
        });
        SystemClock.sleep(CatalogSearch.INPUT_DELAY_MS + 200);
        assertEquals("Closing the sheet must cancel its queued search", 1, searches.get());
        host.recreate(); assertFalse(searchHasTag("photo-search-query"));
        assertFalse(hasTag("photo-review-amount-1")); assertFalse(enabled("photo-save"));
        assertEquals(1, analyses.get()); assertEquals(0, writes.get());
    }
    @Test public void photoSearchReadFailureStaysInlineAndExplicitRetryDoesNotSelectOrSave() throws Exception {
        lowItem = true; unmatched = true; failSearch = true; prepareSynthetic(false); analyzeWithConsent();
        await(() -> hasTag("photo-review-item-1"), "An unresolved photo item should be available");
        clickTag("photo-review-choose-1");
        await(() -> searchHasTag("photo-search-retry"), "Read failures should show an inline retry instead of another popup");
        assertEquals(1, searches.get()); assertEquals("Synthetic soup", searchTextOf("photo-search-query"));
        assertFalse(searchHasTag("photo-search-result-0")); assertFalse(enabled("photo-save"));
        failSearch = false;
        onView(withTagValue(is((Object) "photo-search-retry"))).perform(scrollTo(), click());
        await(() -> searchHasTag("photo-search-result-0"), "A successful retry should replace only inline results");
        assertEquals(2, searches.get()); assertFalse(hasTag("photo-review-amount-1"));
        assertFalse(enabled("photo-save")); assertEquals(1, analyses.get()); assertEquals(0, writes.get());
    }
    @Test public void ambiguousBatchOutcomeBlocksDoubleClickAndAnyAutomaticOrManualReplay() throws Exception {
        failSave = true; prepareSynthetic(false); analyzeWithConsent(); await(() -> hasTag("photo-review-item-0"), "Review should appear");
        clickTag("photo-save"); onView(withId(android.R.id.button1)).perform(click());
        host.onActivity(activity -> {
            View save = activity.getWindow().getDecorView().findViewWithTag("photo-save"); assertFalse(save.isEnabled()); save.performClick();
        });
        await(() -> hasTag("photo-error") && !enabled("photo-save"), "Ambiguous write should stay blocked");
        SystemClock.sleep(700);
        host.onActivity(activity -> activity.getWindow().getDecorView().findViewWithTag("photo-save").performClick());
        assertEquals(1, writes.get()); assertEquals(1, analyses.get()); assertTrue(hasTag("photo-review-item-0"));
        assertEquals(Lifecycle.State.RESUMED, host.getState()); assertTrue(preparedFile().exists());
    }
    @Test public void delayedOldAccountAnalysisCannotRenderOrCreateRecordsInReplacementSession() throws Exception {
        delayedAnalysis = true; prepareSynthetic(false); File prepared = preparedFile(); analyzeWithConsent();
        await(() -> analyses.get() == 1, "One analysis should be in flight");
        host.onActivity(activity -> {
            try { Object draft = draft(activity); Field analyzing = draft.getClass().getDeclaredField("analyzing"); analyzing.setAccessible(true); assertTrue(analyzing.getBoolean(draft)); }
            catch (Exception failure) { throw new AssertionError(failure); }
        });
        store.replace(session("replacement-synthetic-session", 18)); analysisResponseGate.countDown();
        await(() -> hasTag("photo-error"), "Replacement account must invalidate the draft");
        assertFalse(hasTag("photo-thumbnail")); assertFalse(hasTag("photo-review-item-0")); assertFalse(prepared.exists());
        assertEquals(0, writes.get()); assertEquals(18, store.current().memberId);
    }

    private File prepareSynthetic(boolean camera) throws Exception {
        File source = camera ? FoodPhotoImage.createCapture(context.getCacheDir()) : File.createTempFile("synthetic-food-fixture-", ".png", context.getCacheDir());
        sources.add(source); Bitmap pixels = Bitmap.createBitmap(240, 160, Bitmap.Config.ARGB_8888); pixels.eraseColor(Color.rgb(230, 220, 200));
        try (FileOutputStream output = new FileOutputStream(source)) { assertTrue(pixels.compress(camera ? Bitmap.CompressFormat.JPEG : Bitmap.CompressFormat.PNG, 90, output)); }
        finally { pixels.recycle(); }
        host.onActivity(activity -> {
            try {
                if (camera) { Object draft = draft(activity); Field capture = draft.getClass().getDeclaredField("capture"); capture.setAccessible(true); capture.set(draft, source); }
                Method accept = PhotoMealActivity.class.getDeclaredMethod("acceptPhoto", Uri.class, File.class); accept.setAccessible(true);
                accept.invoke(activity, Uri.fromFile(source), camera ? source : null);
            } catch (Exception failure) { throw new AssertionError(failure); }
        }); await(() -> enabled("photo-analyze"), "Synthetic image preparation should finish without HTTP"); return source;
    }
    private void analyzeWithConsent() { clickTag("photo-analyze"); onView(withId(android.R.id.button1)).perform(click()); }
    private void clickTag(String tag) { onView(withTagValue(is((Object) tag))).perform(scrollTo(), click()); }
    private boolean hasTag(String tag) {
        if (host.getState() == Lifecycle.State.DESTROYED) return false;
        AtomicBoolean exists = new AtomicBoolean(); host.onActivity(activity -> exists.set(activity.getWindow().getDecorView().findViewWithTag(tag) != null)); return exists.get();
    }
    private boolean enabled(String tag) {
        if (host.getState() == Lifecycle.State.DESTROYED) return false;
        AtomicBoolean enabled = new AtomicBoolean(); host.onActivity(activity -> { View view = activity.getWindow().getDecorView().findViewWithTag(tag); enabled.set(view != null && view.isEnabled()); }); return enabled.get();
    }
    private String textOf(String tag) {
        AtomicReference<String> value = new AtomicReference<>(); host.onActivity(activity -> value.set(((TextView) activity.getWindow().getDecorView().findViewWithTag(tag)).getText().toString())); return value.get();
    }
    private void setAmount(String tag, String text) { host.onActivity(activity -> ((EditText) activity.getWindow().getDecorView().findViewWithTag(tag)).setText(text)); }
    private boolean searchHasTag(String tag) {
        AtomicBoolean present = new AtomicBoolean(); host.onActivity(activity -> {
            try {
                BottomSheetDialog dialog = searchDialog(activity);
                present.set(dialog != null && dialog.isShowing() && dialog.getWindow().getDecorView().findViewWithTag(tag) != null);
            } catch (Exception failure) { throw new AssertionError(failure); }
        }); return present.get();
    }
    private String searchTextOf(String tag) {
        AtomicReference<String> text = new AtomicReference<>(); host.onActivity(activity -> {
            try { text.set(((TextView) searchDialog(activity).getWindow().getDecorView().findViewWithTag(tag)).getText().toString()); }
            catch (Exception failure) { throw new AssertionError(failure); }
        }); return text.get();
    }
    private File preparedFile() {
        AtomicReference<File> file = new AtomicReference<>(); host.onActivity(activity -> {
            try { Object draft = draft(activity); Field prepared = draft.getClass().getDeclaredField("prepared"); prepared.setAccessible(true); file.set(((FoodPhotoImage.Prepared) prepared.get(draft)).file); }
            catch (Exception failure) { throw new AssertionError(failure); }
        }); return file.get();
    }
    private void captureSyntheticWidget(String tag, String name) {
        host.onActivity(activity -> {
            View root = activity.getWindow().getDecorView(); View widget = tag == null ? root : root.findViewWithTag(tag);
            assertNotNull(widget); assertTrue(widget.getWidth() > 0 && widget.getHeight() > 0);
            Bitmap screenshot = Bitmap.createBitmap(widget.getWidth(), widget.getHeight(), Bitmap.Config.ARGB_8888);
            try (FileOutputStream output = new FileOutputStream(new File(context.getFilesDir(), name))) {
                widget.draw(new Canvas(screenshot)); assertTrue(screenshot.compress(Bitmap.CompressFormat.PNG, 100, output));
            } catch (Exception failure) { throw new AssertionError("Synthetic widget capture failed", failure); }
            finally { screenshot.recycle(); }
        });
    }
    private static Object draft(PhotoMealActivity activity) throws Exception { Field field = PhotoMealActivity.class.getDeclaredField("state"); field.setAccessible(true); return field.get(activity); }
    private static BottomSheetDialog searchDialog(PhotoMealActivity activity) throws Exception { Field field = PhotoMealActivity.class.getDeclaredField("searchDialog"); field.setAccessible(true); return (BottomSheetDialog) field.get(activity); }
    private static void await(BooleanSupplier ready, String message) {
        long end = SystemClock.uptimeMillis() + 10_000;
        do { if (ready.getAsBoolean()) return; SystemClock.sleep(75); } while (SystemClock.uptimeMillis() < end); fail(message);
    }
    private String detections() {
        return "{\"detections\":[{\"detectedName\":\"Synthetic rice\",\"confidence\":\"HIGH\",\"candidates\":[" + candidate(7, "Synthetic rice", "g", 210) + "]}"
                + (lowItem ? ",{\"detectedName\":\"Synthetic soup\",\"confidence\":\"LOW\",\"candidates\":[" + (unmatched ? "" : candidate(8, "Synthetic soup", "ml", 150)) + "]}" : "") + "]}";
    }
    private static String candidate(int id, String name, String unit, int serving) {
        return "{\"id\":" + id + ",\"name\":\"" + name + "\",\"baseUnit\":\"" + unit + "\",\"baseAmount\":100,\"servingWeight\":" + serving
                + ",\"calories\":200,\"carbohydrate\":30,\"protein\":5,\"fat\":2,\"nutritionComplete\":true}";
    }
    private static MockResponse json(int status, String body) { return new MockResponse().setResponseCode(status).setHeader("Content-Type", "application/json").setBody(body); }
    private static SessionSnapshot session(String key, long id) {
        JsonObject member = new JsonObject(); member.addProperty("id", id); member.addProperty("dailyCalorieGoal", 2000);
        member.addProperty("profileCompleted", true);
        return new SessionSnapshot(key, id, "synthetic-access", "synthetic-refresh", System.currentTimeMillis() + 3600000, System.currentTimeMillis() + 7200000, member);
    }
    private static void onMain(Runnable action) { InstrumentationRegistry.getInstrumentation().runOnMainSync(action); }
    private static final class MemoryStore implements SessionStore {
        private SessionSnapshot current;
        public synchronized SessionSnapshot current() { return current; }
        public synchronized void replace(SessionSnapshot next) { current = next; }
        public synchronized boolean replaceIfCurrent(SessionSnapshot expected, SessionSnapshot next) { if (current == null || !current.sameTokens(expected)) return false; current = next; return true; }
        public synchronized boolean clearIfCurrent(SessionSnapshot expected) { if (current == null || !current.sameTokens(expected)) return false; current = null; return true; }
        public synchronized SessionSnapshot clear() { SessionSnapshot previous = current; current = null; return previous; }
        public boolean lastClearWasPersistent() { return true; }
    }
}
