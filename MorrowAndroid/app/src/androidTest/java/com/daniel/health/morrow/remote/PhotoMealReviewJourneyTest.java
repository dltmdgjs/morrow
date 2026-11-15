package com.daniel.health.morrow.remote;

import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Canvas;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;
import androidx.lifecycle.Lifecycle;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.daniel.health.morrow.BuildConfig;
import com.daniel.health.morrow.PhotoMealActivity;
import com.daniel.health.morrow.PhotoMealFragment;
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
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.ViewMatchers.withId;
import static androidx.test.espresso.matcher.ViewMatchers.withTagValue;
import static androidx.test.espresso.matcher.ViewMatchers.withText;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayed;
import static org.hamcrest.Matchers.containsString;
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
    private volatile boolean lowItem, unmatched, failSave, delayedAnalysis, failSearch, eggItem, genericEggSearch,
            allUnmatched, tenItems, malformedAnalysis, ambiguousNutrition, longNameItem, decimalDefaults, duplicateSelections;
    private volatile String firstConfidence = "HIGH", secondConfidence = "LOW";
    private Configuration previousConfiguration;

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
                        record.add("foodMasterId", items.get(i).getAsJsonObject().get("foodMasterId").deepCopy());
                        record.addProperty("date", "2026-10-01"); record.addProperty("mealType", "LUNCH"); response.add(record);
                    }
                    return json(201, response.toString());
                }
                if ("GET".equals(request.getMethod()) && path.equals("/api/foods/search")) {
                    if (genericEggSearch && "계란".equals(request.getRequestUrl().queryParameter("keyword"))) {
                        searches.incrementAndGet();
                        return json(200, "[" + candidate(11, "계란", "g", 50) + "]");
                    }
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
        if (previousConfiguration != null) onMain(() -> context.getResources().updateConfiguration(
                previousConfiguration, context.getResources().getDisplayMetrics()));
        if (instance != null) onMain(() -> { try { instance.set(null, previous); } catch (Exception failure) { throw new AssertionError(failure); } });
        if (store != null) store.clear();
        for (File source : sources) { if (source != null && source.isFile()) assertTrue(source.delete()); }
        if (server != null) server.shutdown();
        assertEquals("No other endpoint is authorized in the photo fixture", 0, unexpected.get());
    }

    @Test public void declineSendsNothingThenDefaultsCalculateAndEditedAmountsAreSavedOnce() throws Exception {
        lowItem = true; File source = prepareSynthetic(false);
        clickTag("photo-analyze"); onView(withId(android.R.id.button2)).perform(click());
        assertEquals(0, server.getRequestCount()); assertTrue(source.exists());
        analyzeWithConsent(); await(() -> hasTag("photo-review-item-1"), "Two detected items should be reviewed");
        assertEquals(1, analyses.get()); assertEquals(0, writes.get());
        assertFalse(hasTag("photo-review-amount-0")); assertTrue(enabled("photo-save")); assertFalse(hasTag("photo-review-amount-1"));
        assertEquals("720 kcal", textOf(FoodNutritionCard.tag("calories", "amount")));
        chooseCandidate(0, 0); assertEquals("210", textOf("photo-review-amount-0"));
        assertTrue(enabled("photo-save")); assertTrue(visible("photo-nutrition-preview"));
        chooseCandidate(1, 0);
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
        chooseCandidate(0, 0);
        setAmount("photo-review-amount-0", "75");
        chooseCandidate(0, 0);
        assertEquals("Reselecting the same confirmed catalog candidate must preserve the edited quantity", "75", textOf("photo-review-amount-0"));
        File before = preparedFile();
        host.recreate(); assertEquals("75", textOf("photo-review-amount-0")); assertEquals(before, preparedFile());
        assertTrue(before.exists()); assertTrue(hasTag("photo-thumbnail")); assertTrue(hasTag("photo-nutrition-preview"));
        assertEquals(1, analyses.get()); assertEquals(0, writes.get());
    }
    @Test public void allHighDetectionsImmediatelyUseDatabaseDefaultsAndEditingRecalculatesWithoutWrites() throws Exception {
        lowItem = true; secondConfidence = "HIGH";
        File source = prepareSynthetic(false); analyzeWithConsent();
        await(() -> hasTag("photo-review-item-1"), "Both HIGH detections should have editable defaults");
        assertEquals("자동 선택된 음식과 양을 확인해주세요.", textOf("photo-review-defaults"));
        assertFalse(hasTag("photo-review-amount-0")); assertFalse(hasTag("photo-review-amount-1"));
        assertTrue(enabled("photo-save")); assertEquals("720 kcal", textOf(FoodNutritionCard.tag("calories", "amount")));
        host.onActivity(activity -> {
            try {
                for (FoodPhotoReview.Item item : review(activity).items) {
                    assertNotNull("The first complete catalog candidate is the initial selection", item.selected);
                    assertTrue(item.isDefaultSelection()); assertTrue(item.ready());
                    assertNotNull("Defaults calculate from database nutrition immediately", item.preview(null).calories);
                }
            } catch (Exception failure) { throw new AssertionError(failure); }
        });
        assertEquals(0, writes.get());
        chooseCandidate(0, 0); setAmount("photo-review-amount-0", "60");
        assertFalse(hasTag("photo-review-amount-1")); assertTrue(enabled("photo-save"));
        assertEquals("420 kcal", textOf(FoodNutritionCard.tag("calories", "amount")));
        chooseCandidate(1, 0); setAmount("photo-review-amount-1", "100");
        assertTrue(visible("photo-nutrition-preview")); assertTrue(enabled("photo-save"));
        assertEquals("320 kcal", textOf(FoodNutritionCard.tag("calories", "amount")));
        assertEquals("48 g", textOf(FoodNutritionCard.tag("carbohydrate", "amount")));
        assertEquals("8 g", textOf(FoodNutritionCard.tag("protein", "amount")));
        assertEquals("3.2 g", textOf(FoodNutritionCard.tag("fat", "amount")));
        assertEquals(1, analyses.get()); assertEquals(0, searches.get()); assertEquals(0, writes.get());
        assertTrue("Original synthetic image stays unchanged throughout review", source.exists());
    }
    @Test public void mediumConfidenceUsesTheFirstDatabaseDefaultWithoutASeparateFoodConfirmation() throws Exception {
        firstConfidence = "MEDIUM"; prepareSynthetic(false); analyzeWithConsent();
        await(() -> hasTag("photo-review-item-0"), "MEDIUM detection must remain reviewable");
        assertFalse(hasTag("photo-review-amount-0")); assertTrue(enabled("photo-save"));
        assertEquals("210 g", textOf("photo-review-quantity-0"));
        assertTrue(visible("photo-nutrition-preview")); assertTrue(enabled("photo-save"));
        assertEquals("420 kcal", textOf(FoodNutritionCard.tag("calories", "amount")));
        assertEquals(1, analyses.get()); assertEquals(0, writes.get());
    }
    @Test public void highAndMediumDefaultsShowNutritionInOneCompactCardWithoutAnySearchOrConfirmationClick() throws Exception {
        lowItem = true; secondConfidence = "MEDIUM";
        File source = prepareSynthetic(false); analyzeWithConsent();
        await(() -> hasTag("photo-review-item-1"), "Both foods should appear in one compact card");
        assertEquals(1, taggedCount("photo-review-card"));
        assertFalse(hasTag("photo-review-amount-0")); assertFalse(hasTag("photo-review-amount-1"));
        assertTrue(visible("photo-nutrition-preview")); assertTrue(enabled("photo-save"));
        assertTrue(textOf("photo-review-quantity-0").contains("210"));
        assertTrue(textOf("photo-review-quantity-1").contains("150"));
        assertFalse("Default selection removes the redundant shared confirmation step", hasTag("photo-review-confirm-all"));
        assertTrue(enabled("photo-save")); assertTrue(visible("photo-nutrition-preview"));
        assertEquals("720 kcal", textOf(FoodNutritionCard.tag("calories", "amount")));
        assertEquals("108 g", textOf(FoodNutritionCard.tag("carbohydrate", "amount")));
        assertFalse("Default selections keep the rows collapsed", hasTag("photo-review-amount-0"));
        assertFalse(hasTag("photo-review-amount-1"));
        host.onActivity(activity -> {
            try {
                FoodPhotoReview review = review(activity); assertTrue(review.ready());
                assertEquals("210", review.items.get(0).amount); assertEquals("150", review.items.get(1).amount);
                assertTrue(review.items.get(0).isDefaultSelection()); assertTrue(review.items.get(1).isDefaultSelection());
            } catch (Exception failure) { throw new AssertionError(failure); }
        });
        captureSyntheticWidget("photo-review-card", "synthetic-photo-meal-compact-defaults.png");
        captureSyntheticWidget("photo-nutrition-preview", "synthetic-photo-meal-compact-nutrition.png");
        assertEquals(0, searches.get()); assertEquals(0, writes.get()); assertEquals(1, analyses.get()); assertTrue(source.exists());
    }
    @Test public void lowConfidenceAlsoGetsADefaultAndRemainsEditableWithoutSearchOrWrites() throws Exception {
        lowItem = true; prepareSynthetic(false); analyzeWithConsent();
        await(() -> hasTag("photo-review-item-1"), "LOW item should remain inline");
        assertFalse(hasTag("photo-review-confirm-all"));
        assertTrue(visible("photo-nutrition-preview")); assertTrue(enabled("photo-save"));
        host.onActivity(activity -> {
            try {
                FoodPhotoReview review = review(activity);
                assertTrue(review.items.get(0).isConfirmed()); assertTrue(review.items.get(1).isConfirmed());
                assertEquals("LOW", review.items.get(1).confidence); assertTrue(review.items.get(1).isDefaultSelection());
            } catch (Exception failure) { throw new AssertionError(failure); }
        });
        chooseCandidate(1, 0); assertTrue(enabled("photo-save"));
        assertEquals("720 kcal", textOf(FoodNutritionCard.tag("calories", "amount")));
        assertEquals(0, searches.get()); assertEquals(0, writes.get());
    }
    @Test public void differingNutritionProfilesDefaultToFirstAndAllowInlineReplacement() throws Exception {
        ambiguousNutrition = true; prepareSynthetic(false); analyzeWithConsent();
        await(() -> hasTag("photo-review-item-0"), "Different profiles should remain editable");
        assertFalse("An ambiguous nutrition profile must not offer shared confirmation", hasTag("photo-review-confirm-all"));
        assertEquals("420 kcal", textOf(FoodNutritionCard.tag("calories", "amount"))); assertTrue(enabled("photo-save"));
        expandItem(0);
        assertTrue("Distinct nutrition profiles are visible without opening another search", textOf("photo-review-candidate-0-0").contains("단백질"));
        assertTrue(textOf("photo-review-candidate-0-1").contains("지방"));
        chooseCandidate(0, 1);
        assertEquals("200 kcal", textOf(FoodNutritionCard.tag("calories", "amount")));
        assertTrue(enabled("photo-save")); assertEquals(0, searches.get()); assertEquals(0, writes.get());
    }
    @Test public void tenCollapsedFoodsUseOneCardWithCompactRowsAndComfortableTouchTargets() throws Exception {
        tenItems = true; prepareSynthetic(false); analyzeWithConsent();
        await(() -> hasTag("photo-review-item-9"), "Ten detections should share one compact card");
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        assertEquals(1, taggedCount("photo-review-card"));
        host.onActivity(activity -> {
            View root = activity.getWindow().getDecorView();
            float density = activity.getResources().getDisplayMetrics().density;
            float totalHeight = 0;
            for (int i = 0; i < 10; i++) {
                View row = root.findViewWithTag("photo-review-item-" + i);
                assertNotNull(row); assertTrue("Collapsed row remains tappable", row.getHeight() >= 48 * density);
                totalHeight += row.getHeight();
                View choose = root.findViewWithTag("photo-review-choose-" + i);
                assertNotNull(choose); assertTrue("Expand touch target must be at least 48dp", choose.getHeight() >= 48 * density);
                assertNull("No quantity input is repeated in the collapsed list", root.findViewWithTag("photo-review-amount-" + i));
            }
            assertTrue("Ten rows should stay compact rather than ten full-size food cards", totalHeight / 10 < 100 * density);
        });
        captureSyntheticWidget("photo-review-card", "synthetic-photo-meal-ten-compact-rows.png");
        assertEquals("3100 kcal", textOf(FoodNutritionCard.tag("calories", "amount")));
        assertTrue(enabled("photo-save")); assertEquals(0, searches.get()); assertEquals(0, writes.get());
    }
    @Test public void compactRowsWrapAtLargeFontWithoutClippingFoodNamesAndKeepInlineChoicesTappable() throws Exception {
        longNameItem = true; prepareSynthetic(false); analyzeWithConsent();
        await(() -> hasTag("photo-review-item-0"), "A preparation choice should be available");
        host.onActivity(activity -> {
            try {
                previousConfiguration = new Configuration(activity.getResources().getConfiguration());
                Configuration enlarged = new Configuration(previousConfiguration); enlarged.fontScale = 1.35f;
                activity.getResources().updateConfiguration(enlarged, activity.getResources().getDisplayMetrics());
                Method render = PhotoMealFragment.class.getDeclaredMethod("render"); render.setAccessible(true); render.invoke(photoFragment(activity));
            } catch (Exception failure) { throw new AssertionError(failure); }
        });
        expandItem(0); InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        host.onActivity(activity -> {
            View root = activity.getWindow().getDecorView();
            assertEquals("This check must actually use larger text", 1.35f, activity.getResources().getConfiguration().fontScale, .001f);
            float density = activity.getResources().getDisplayMetrics().density;
            TextView name = root.findViewWithTag("photo-review-name-0");
            assertNotNull(name.getLayout());
            assertTrue("A long synthetic food name should exercise multiline layout", name.getLayout().getLineCount() > 1);
            assertTrue("Food-name text must not be clipped by a fixed-height compact row",
                    name.getHeight() - name.getCompoundPaddingTop() - name.getCompoundPaddingBottom() >= name.getLayout().getHeight());
            for (int i = 0; i < 2; i++) {
                View choice = root.findViewWithTag("photo-review-candidate-0-" + i);
                assertNotNull(choice); assertTrue("Inline selection targets stay at least 48dp", choice.getHeight() >= 48 * density);
            }
        });
        captureSyntheticWidget("photo-review-card", "synthetic-photo-meal-large-font-inline.png");
        assertEquals("400 kcal", textOf(FoodNutritionCard.tag("calories", "amount")));
        assertTrue(enabled("photo-save")); assertEquals(0, searches.get()); assertEquals(0, writes.get());
    }
    @Test public void genericEggUsesTheFirstCookedCandidateAndSavesOnlyAfterExplicitSaveConfirmation() throws Exception {
        eggItem = true; File source = prepareSynthetic(false); analyzeWithConsent();
        await(() -> hasTag("photo-review-item-0"), "Generic egg should receive an editable cooked default");
        assertEquals("삶은 달걀", textOf("photo-review-name-0"));
        assertFalse(hasTag("photo-review-amount-0")); assertTrue(enabled("photo-save"));
        assertEquals("100 kcal", textOf(FoodNutritionCard.tag("calories", "amount")));
        assertFalse("An unspecified egg must not offer shared confirmation", hasTag("photo-review-confirm-all"));
        assertTrue(visible("photo-nutrition-preview")); assertTrue(enabled("photo-save"));
        expandItem(0);
        assertTrue("Other preparations remain inline alternatives", hasTag("photo-review-candidate-0-1"));
        captureSyntheticWidget("photo-review-card", "synthetic-photo-meal-egg-inline.png");
        host.onActivity(activity -> {
            try {
                FoodPhotoReview.Item item = review(activity).items.get(0); assertNotNull(item.selected);
                assertEquals("계란", item.detectedName); assertTrue(item.isDefaultSelection());
                assertEquals(9, FoodPhotoReview.masterId(item.selected)); assertEquals("50", item.amount);
                assertEquals(2, item.candidates.size());
                for (JsonObject candidate : item.candidates) {
                    assertFalse("A safe egg candidate is not an egg rice bowl", candidate.get("name").getAsString().contains("덮밥"));
                }
            } catch (Exception failure) { throw new AssertionError(failure); }
        });
        assertEquals(0, writes.get()); chooseCandidate(0, 0);
        assertEquals("삶은 달걀", textOf("photo-review-name-0"));
        assertEquals("50", textOf("photo-review-amount-0"));
        assertTrue(visible("photo-nutrition-preview")); assertTrue(enabled("photo-save"));
        assertEquals("100 kcal", textOf(FoodNutritionCard.tag("calories", "amount")));
        clickTag("photo-save"); onView(withId(android.R.id.button1)).perform(click());
        await(() -> host.getState() == Lifecycle.State.DESTROYED, "Explicitly confirmed egg should save successfully");
        assertEquals(1, writes.get()); JsonArray items = submitted.get().getAsJsonArray("items");
        assertEquals(1, items.size());
        assertEquals(9, items.get(0).getAsJsonObject().get("foodMasterId").getAsLong());
        assertEquals("50", items.get(0).getAsJsonObject().get("amount").getAsString());
        assertEquals("No AI dish name or nutrients may be sent as the saved food", 2, items.get(0).getAsJsonObject().size());
        assertEquals(0, searches.get()); assertTrue(source.exists()); assertEquals(17, store.current().memberId);
    }
    @Test public void defaultDetectionAndNutritionSurviveRotationWithoutAnotherUploadOrWrite() throws Exception {
        File source = prepareSynthetic(false); analyzeWithConsent();
        await(() -> hasTag("photo-review-item-0"), "HIGH detection should receive a database default");
        File before = preparedFile(); assertEquals("420 kcal", textOf(FoodNutritionCard.tag("calories", "amount")));
        assertFalse(hasTag("photo-review-amount-0")); assertTrue(enabled("photo-save"));
        host.recreate();
        assertTrue(hasTag("photo-review-item-0")); assertFalse(hasTag("photo-review-amount-0"));
        assertTrue(enabled("photo-save")); assertEquals("420 kcal", textOf(FoodNutritionCard.tag("calories", "amount")));
        host.onActivity(activity -> {
            try { FoodPhotoReview.Item item = review(activity).items.get(0); assertNotNull(item.selected);
                assertEquals(7, FoodPhotoReview.masterId(item.selected)); assertEquals("210", item.amount); assertTrue(item.isDefaultSelection()); }
            catch (Exception failure) { throw new AssertionError(failure); }
        });
        assertEquals(before, preparedFile()); assertTrue(before.exists()); assertTrue(source.exists());
        assertEquals(1, analyses.get()); assertEquals(0, searches.get()); assertEquals(0, writes.get());
    }
    @Test public void explicitGeneralSearchCanReplaceTheAutomaticEggDefaultWithoutAnyWrite() throws Exception {
        eggItem = true; genericEggSearch = true;
        File source = prepareSynthetic(false); analyzeWithConsent();
        await(() -> hasTag("photo-review-item-0"), "Generic egg receives its first complete cooked candidate");
        openSearch(0);
        await(() -> searchHasTag("photo-search-result-0"), "Explicit general search may return a plain egg row");
        assertEquals("계란", searchTextOf("photo-search-query")); assertEquals(1, searches.get());
        onView(withTagValue(is((Object) "photo-search-result-0"))).perform(scrollTo(), click());
        await(() -> !searchHasTag("photo-search-query"), "Explicit search choice should close its sheet");
        assertEquals("계란", textOf("photo-review-name-0")); assertTrue(enabled("photo-save"));
        assertEquals("100 kcal", textOf(FoodNutritionCard.tag("calories", "amount")));
        host.onActivity(activity -> {
            try { FoodPhotoReview.Item item = review(activity).items.get(0);
                assertEquals(11, FoodPhotoReview.masterId(item.selected)); assertTrue(item.ready()); assertFalse(item.isDefaultSelection()); }
            catch (Exception failure) { throw new AssertionError(failure); }
        });
        assertEquals(0, writes.get()); chooseCandidate(0, 0);
        assertEquals("삶은 달걀", textOf("photo-review-name-0"));
        assertEquals("50", textOf("photo-review-amount-0")); assertFalse(hasTag("photo-error"));
        assertTrue(visible("photo-nutrition-preview")); assertTrue(enabled("photo-save"));
        assertEquals("100 kcal", textOf(FoodNutritionCard.tag("calories", "amount")));
        assertEquals(1, analyses.get()); assertEquals(1, searches.get()); assertEquals(0, writes.get());
        assertTrue("Changing a catalog selection never changes the original image", source.exists());
        assertEquals(17, store.current().memberId);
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
    @Test public void automaticallySelectedLowItemIsNotSilentlySkippedAndCanBeRemovedExplicitly() throws Exception {
        lowItem = true; prepareSynthetic(false); analyzeWithConsent(); await(() -> hasTag("photo-review-item-1"), "LOW item should be visible");
        assertEquals("720 kcal", textOf(FoodNutritionCard.tag("calories", "amount")));
        assertTrue(enabled("photo-save")); assertEquals(0, writes.get());
        clickTag("photo-review-remove-1"); assertFalse(hasTag("photo-review-item-1")); assertTrue(enabled("photo-save")); assertEquals(0, writes.get());
        assertEquals("420 kcal", textOf(FoodNutritionCard.tag("calories", "amount")));
    }
    @Test public void unmatchedKimchiIsExcludedWithoutSearchAndOnlyConfirmedRemainingFoodIsSaved() throws Exception {
        lowItem = true; unmatched = true; prepareSynthetic(false); analyzeWithConsent();
        await(() -> hasTag("photo-review-excluded"), "Unmatched food should be disclosed as excluded");
        assertTrue(textOf("photo-review-excluded").contains("김치"));
        assertFalse(hasTag("photo-review-item-1")); assertTrue(enabled("photo-save"));
        assertEquals(0, searches.get()); assertEquals(0, writes.get());
        assertTrue(enabled("photo-save")); assertEquals("420 kcal", textOf(FoodNutritionCard.tag("calories", "amount")));
        assertEquals("기록할 음식의 영양", textOf(FoodNutritionCard.TITLE_TAG));
        assertEquals("하루 목표 대비 · 기록할 음식만", textOf(FoodNutritionCard.COMPARISON_TAG));
        clickTag("photo-save"); onView(withId(android.R.id.button1)).perform(click());
        await(() -> host.getState() == Lifecycle.State.DESTROYED, "Only the retained confirmed food should save");
        JsonArray items = submitted.get().getAsJsonArray("items"); assertEquals(1, items.size());
        assertEquals(7, items.get(0).getAsJsonObject().get("foodMasterId").getAsLong());
        assertEquals(1, analyses.get()); assertEquals(0, searches.get()); assertEquals(1, writes.get());
    }
    @Test public void allUnmatchedFoodsHaveAnHonestEmptyStateAndNeverZeroNutritionOrAnEmptySave() throws Exception {
        allUnmatched = true; File source = prepareSynthetic(false); analyzeWithConsent();
        await(() -> hasTag("photo-review-excluded"), "Excluded labels must remain visible in the empty state");
        assertTrue(textOf("photo-review-excluded").contains("김치"));
        assertFalse(hasTag("photo-review-item-0")); assertFalse(enabled("photo-save")); assertNutritionUnconfirmed();
        host.onActivity(activity -> {
            try {
                FoodPhotoReview review = review(activity); assertTrue(review.items.isEmpty()); assertFalse(review.ready());
                assertNull("No zero-valued nutrition is invented for an empty review", review.preview(null).calories);
                attemptHiddenSave(activity);
            } catch (Exception failure) { throw new AssertionError(failure); }
        });
        assertEquals(0, searches.get()); assertEquals(0, writes.get()); assertEquals(1, analyses.get()); assertTrue(source.exists());
        host.recreate(); assertTrue(hasTag("photo-review-excluded")); assertFalse(hasTag("photo-review-item-0"));
        assertNutritionUnconfirmed(); assertEquals(0, writes.get());
        captureSyntheticWidget(null, "synthetic-photo-meal-all-unmatched.png");
    }
    @Test public void malformedAnalysisIsAnErrorRatherThanTheUserApprovedMissingCatalogExclusion() throws Exception {
        malformedAnalysis = true; prepareSynthetic(false); analyzeWithConsent();
        await(() -> hasTag("photo-error"), "Malformed response must show an error");
        assertFalse(hasTag("photo-review-card")); assertFalse(hasTag("photo-review-excluded"));
        assertFalse(enabled("photo-save")); assertEquals(1, analyses.get()); assertEquals(0, searches.get()); assertEquals(0, writes.get());
    }
    @Test public void inlinePhotoSearchDebouncesTypingAndClosingCancelsPendingReadAcrossRotation() throws Exception {
        lowItem = true; prepareSynthetic(false); analyzeWithConsent();
        await(() -> hasTag("photo-review-item-1"), "An unresolved photo item should be available");
        AtomicReference<View> originalInput = new AtomicReference<>();
        host.onActivity(activity -> {
            try {
                Object state = draft(activity); Field reviewField = state.getClass().getDeclaredField("review"); reviewField.setAccessible(true);
                FoodPhotoReview review = (FoodPhotoReview) reviewField.get(state);
                Method search = PhotoMealFragment.class.getDeclaredMethod("showSearch", FoodPhotoReview.Item.class); search.setAccessible(true);
                search.invoke(photoFragment(activity), review.items.get(1));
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
                assertFalse("Photo search content must not drag its surrounding popup", dialog.getBehavior().isDraggable());
                android.view.ViewParent parent = query.getParent();
                while (parent != null && !(parent instanceof android.widget.ScrollView)) parent = parent.getParent();
                assertNotNull("Photo search must retain its own scroll viewport", parent);
                assertFalse(((android.widget.ScrollView) parent).isNestedScrollingEnabled());
                assertSame("Results must not recreate the input or move it into another dialog", originalInput.get(), query);
                query.setText(""); assertNull(dialog.getWindow().getDecorView().findViewWithTag("photo-search-result-0"));
                query.setText("Synthetic soup"); dialog.dismiss();
            } catch (Exception failure) { throw new AssertionError(failure); }
        });
        SystemClock.sleep(CatalogSearch.INPUT_DELAY_MS + 200);
        assertEquals("Closing the sheet must cancel its queued search", 1, searches.get());
        host.recreate(); assertFalse(searchHasTag("photo-search-query"));
        assertFalse(hasTag("photo-review-amount-1")); assertTrue(enabled("photo-save"));
        assertEquals(1, analyses.get()); assertEquals(0, writes.get());
    }
    @Test public void photoSearchReadFailureStaysInlineAndExplicitRetryDoesNotSelectOrSave() throws Exception {
        lowItem = true; failSearch = true; prepareSynthetic(false); analyzeWithConsent();
        await(() -> hasTag("photo-review-item-1"), "An unresolved photo item should be available");
        openSearch(1);
        await(() -> searchHasTag("photo-search-retry"), "Read failures should show an inline retry instead of another popup");
        assertEquals(1, searches.get()); assertEquals("Synthetic soup", searchTextOf("photo-search-query"));
        assertFalse(searchHasTag("photo-search-result-0")); assertTrue(enabled("photo-save"));
        failSearch = false;
        onView(withTagValue(is((Object) "photo-search-retry"))).perform(scrollTo(), click());
        await(() -> searchHasTag("photo-search-result-0"), "A successful retry should replace only inline results");
        assertEquals(2, searches.get()); assertFalse(hasTag("photo-review-amount-1"));
        assertTrue(enabled("photo-save")); assertEquals(1, analyses.get()); assertEquals(0, writes.get());
    }
    @Test public void ambiguousBatchOutcomeBlocksDoubleClickAndAnyAutomaticOrManualReplay() throws Exception {
        failSave = true; prepareSynthetic(false); analyzeWithConsent(); await(() -> hasTag("photo-review-item-0"), "Review should appear");
        chooseCandidate(0, 0);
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

    @Test public void firstDatabaseCandidateCalculatesImmediatelyButCancelSendsNothingAndExplicitSaveUsesItsOriginalIdAndAmount() throws Exception {
        decimalDefaults = true; File source = prepareSynthetic(false); analyzeWithConsent();
        await(() -> hasTag("photo-review-item-0"), "A complete first candidate should appear selected immediately");
        assertTrue(hasTag("photo-review-defaults")); assertTrue(enabled("photo-save"));
        assertFalse(hasTag("photo-review-confirm-all")); assertFalse(hasTag("photo-review-item-1"));
        assertTrue(textOf("photo-review-excluded").contains("일치 후보 없음"));
        assertEquals("501 kcal", textOf(FoodNutritionCard.tag("calories", "amount")));
        assertEquals("75.15 g", textOf(FoodNutritionCard.tag("carbohydrate", "amount")));
        assertEquals("12.53 g", textOf(FoodNutritionCard.tag("protein", "amount")));
        assertEquals("5.01 g", textOf(FoodNutritionCard.tag("fat", "amount")));
        host.onActivity(activity -> {
            try {
                FoodPhotoReview.Item item = review(activity).items.get(0);
                assertTrue(item.isDefaultSelection()); assertTrue(item.ready());
                assertEquals("LOW", item.confidence); assertEquals(99, FoodPhotoReview.masterId(item.selected));
                assertEquals("250.5", item.amount); assertEquals("ml", item.selected.get("baseUnit").getAsString());
                assertEquals(0, item.selected.get("baseAmount").getAsBigDecimal().compareTo(new java.math.BigDecimal("100")));
                assertEquals(0, item.selected.get("calories").getAsBigDecimal().compareTo(new java.math.BigDecimal("200")));
                assertEquals(99, FoodPhotoReview.masterId(item.candidates.get(0)));
                assertEquals(7, FoodPhotoReview.masterId(item.candidates.get(1)));
            } catch (Exception failure) { throw new AssertionError(failure); }
        });
        assertEquals(1, analyses.get()); assertEquals(0, searches.get()); assertEquals(0, writes.get());
        File prepared = preparedFile();
        clickTag("photo-save"); assertEquals(0, writes.get());
        onView(withId(android.R.id.button2)).perform(click());
        assertEquals("Canceling the save dialog cannot submit a record", 0, writes.get());
        assertEquals(Lifecycle.State.RESUMED, host.getState()); assertTrue(source.exists()); assertTrue(prepared.exists());
        clickTag("photo-save"); onView(withId(android.R.id.button1)).perform(click());
        await(() -> host.getState() == Lifecycle.State.DESTROYED, "Only the final explicit save should finish the draft");
        assertEquals(1, writes.get()); JsonObject body = submitted.get();
        assertEquals("2026-10-01", body.get("date").getAsString()); assertEquals("LUNCH", body.get("mealType").getAsString());
        assertEquals(1, body.getAsJsonArray("items").size()); JsonObject saved = body.getAsJsonArray("items").get(0).getAsJsonObject();
        assertEquals(99, saved.get("foodMasterId").getAsLong()); assertEquals("250.5", saved.get("amount").getAsString());
        assertEquals(2, saved.size()); assertTrue(source.exists()); assertFalse(prepared.exists());
    }

    @Test public void changingTheAutomaticDefaultUsesTheAlternativeDatabaseUnitAndPortionAndPreservesCandidateOrder() throws Exception {
        decimalDefaults = true; File source = prepareSynthetic(false); analyzeWithConsent();
        await(() -> hasTag("photo-review-item-0"), "The first candidate should be selected before any interaction");
        assertEquals("501 kcal", textOf(FoodNutritionCard.tag("calories", "amount")));
        chooseCandidate(0, 1);
        assertEquals("161", textOf("photo-review-amount-0"));
        assertEquals("160 kcal", textOf(FoodNutritionCard.tag("calories", "amount")));
        assertEquals("24 g", textOf(FoodNutritionCard.tag("carbohydrate", "amount")));
        assertEquals("8 g", textOf(FoodNutritionCard.tag("protein", "amount")));
        assertEquals("2 g", textOf(FoodNutritionCard.tag("fat", "amount")));
        host.onActivity(activity -> {
            try {
                FoodPhotoReview.Item item = review(activity).items.get(0);
                assertFalse(item.isDefaultSelection()); assertTrue(item.ready()); assertEquals("LOW", item.confidence);
                assertEquals(7, FoodPhotoReview.masterId(item.selected)); assertEquals("g", item.selected.get("baseUnit").getAsString());
                assertEquals(0, item.selected.get("baseAmount").getAsBigDecimal().compareTo(new java.math.BigDecimal("80.50")));
                assertEquals(0, item.selected.get("calories").getAsBigDecimal().compareTo(new java.math.BigDecimal("80")));
                assertEquals(99, FoodPhotoReview.masterId(item.candidates.get(0))); assertEquals(7, FoodPhotoReview.masterId(item.candidates.get(1)));
            } catch (Exception failure) { throw new AssertionError(failure); }
        });
        assertEquals(0, writes.get()); assertEquals(0, searches.get());
        clickTag("photo-save"); onView(withId(android.R.id.button1)).perform(click());
        await(() -> host.getState() == Lifecycle.State.DESTROYED, "The changed selection saves only after explicit confirmation");
        assertEquals(1, writes.get()); JsonObject saved = submitted.get().getAsJsonArray("items").get(0).getAsJsonObject();
        assertEquals(7, saved.get("foodMasterId").getAsLong()); assertEquals("161", saved.get("amount").getAsString());
        assertEquals(2, saved.size()); assertTrue(source.exists()); assertEquals(1, analyses.get());
    }

    @Test public void cancelingReanalysisWarnsAndKeepsEditedSelectionPortionAndNutritionWithoutAnotherRequest() throws Exception {
        prepareSynthetic(false); analyzeWithConsent();
        await(() -> hasTag("photo-review-item-0"), "The initial default should be ready");
        setAmount("photo-review-amount-0", "60"); File prepared = preparedFile();
        assertEquals("120 kcal", textOf(FoodNutritionCard.tag("calories", "amount")));
        clickTag("photo-analyze");
        onView(withText(containsString("선택한 음식과 먹은 양이 초기화됩니다."))).check(matches(isDisplayed()));
        onView(withId(android.R.id.button2)).perform(click());
        assertEquals(1, analyses.get()); assertEquals(0, searches.get()); assertEquals(0, writes.get());
        assertEquals(prepared, preparedFile()); assertTrue(prepared.exists());
        assertEquals("60", textOf("photo-review-amount-0")); assertEquals("120 kcal", textOf(FoodNutritionCard.tag("calories", "amount")));
        host.onActivity(activity -> {
            try { FoodPhotoReview.Item item = review(activity).items.get(0);
                assertEquals(7, FoodPhotoReview.masterId(item.selected)); assertEquals("60", item.amount); assertTrue(item.ready()); }
            catch (Exception failure) { throw new AssertionError(failure); }
        });
    }

    @Test public void repeatedDefaultFoodIdsStaySeparateWithAVisibleWarningUntilTheUserRemovesOne() throws Exception {
        duplicateSelections = true; prepareSynthetic(false); analyzeWithConsent();
        await(() -> hasTag("photo-review-item-1"), "Both detections must be retained even when their first candidates share an ID");
        assertTrue(hasTag("photo-review-duplicates")); assertTrue(enabled("photo-save"));
        assertEquals("840 kcal", textOf(FoodNutritionCard.tag("calories", "amount")));
        host.onActivity(activity -> {
            try {
                FoodPhotoReview review = review(activity); assertEquals(2, review.items.size());
                for (FoodPhotoReview.Item item : review.items) {
                    assertEquals(7, FoodPhotoReview.masterId(item.selected)); assertEquals("210", item.amount);
                    assertTrue(item.isDefaultSelection()); assertTrue(item.ready());
                }
            } catch (Exception failure) { throw new AssertionError(failure); }
        });
        assertEquals(0, writes.get()); clickTag("photo-save");
        onView(withText(containsString("같은 음식이 여러 번 선택되어 있어요."))).check(matches(isDisplayed()));
        onView(withId(android.R.id.button2)).perform(click()); assertEquals(0, writes.get());
        clickTag("photo-review-remove-1");
        assertFalse(hasTag("photo-review-item-1")); assertFalse(hasTag("photo-review-duplicates"));
        assertTrue(enabled("photo-save")); assertEquals("420 kcal", textOf(FoodNutritionCard.tag("calories", "amount")));
        assertEquals(1, analyses.get()); assertEquals(0, searches.get()); assertEquals(0, writes.get());
    }

    private File prepareSynthetic(boolean camera) throws Exception {
        File source = camera ? FoodPhotoImage.createCapture(context.getCacheDir()) : File.createTempFile("synthetic-food-fixture-", ".png", context.getCacheDir());
        sources.add(source); Bitmap pixels = Bitmap.createBitmap(240, 160, Bitmap.Config.ARGB_8888); pixels.eraseColor(Color.rgb(230, 220, 200));
        try (FileOutputStream output = new FileOutputStream(source)) { assertTrue(pixels.compress(camera ? Bitmap.CompressFormat.JPEG : Bitmap.CompressFormat.PNG, 90, output)); }
        finally { pixels.recycle(); }
        host.onActivity(activity -> {
            try {
                if (camera) { Object draft = draft(activity); Field capture = draft.getClass().getDeclaredField("capture"); capture.setAccessible(true); capture.set(draft, source); }
                Method accept = PhotoMealFragment.class.getDeclaredMethod("acceptPhoto", Uri.class, File.class); accept.setAccessible(true);
                accept.invoke(photoFragment(activity), Uri.fromFile(source), camera ? source : null);
            } catch (Exception failure) { throw new AssertionError(failure); }
        }); await(() -> enabled("photo-analyze"), "Synthetic image preparation should finish without HTTP"); return source;
    }
    private void analyzeWithConsent() {
        boolean needsAgreement = !HealthGateway.get(context).hasFoodPhotoConsent();
        boolean resetsReview = hasTag("photo-review-card");
        clickTag("photo-analyze");
        if (needsAgreement || resetsReview) onView(withId(android.R.id.button1)).perform(click());
    }
    private void clickTag(String tag) { onView(withTagValue(is((Object) tag))).perform(scrollTo(), click()); }
    private void chooseCandidate(int item, int candidate) {
        expandItem(item);
        clickTag("photo-review-candidate-" + item + "-" + candidate);
    }
    private void expandItem(int item) {
        if (!hasTag("photo-review-candidate-" + item + "-0") && !hasTag("photo-review-amount-" + item))
            clickTag("photo-review-choose-" + item);
    }
    private void openSearch(int item) {
        host.onActivity(activity -> {
            try {
                Method search = PhotoMealFragment.class.getDeclaredMethod("showSearch", FoodPhotoReview.Item.class); search.setAccessible(true);
                search.invoke(photoFragment(activity), review(activity).items.get(item));
            } catch (Exception failure) { throw new AssertionError(failure); }
        });
    }
    private void assertNutritionUnconfirmed() {
        assertFalse("Aggregate nutrition must stay hidden until every remaining food is confirmed", visible("photo-nutrition-preview"));
        assertEquals("— kcal", textOf(FoodNutritionCard.tag("calories", "amount")));
        for (String nutrient : new String[]{"carbohydrate", "protein", "fat"})
            assertEquals("Unknown nutrients are not zero", "— g", textOf(FoodNutritionCard.tag(nutrient, "amount")));
    }
    private boolean visible(String tag) {
        if (host.getState() == Lifecycle.State.DESTROYED) return false;
        AtomicBoolean visible = new AtomicBoolean(); host.onActivity(activity -> {
            View view = activity.getWindow().getDecorView().findViewWithTag(tag);
            visible.set(view != null && view.isShown());
        }); return visible.get();
    }
    private boolean hasTag(String tag) {
        if (host.getState() == Lifecycle.State.DESTROYED) return false;
        AtomicBoolean exists = new AtomicBoolean(); host.onActivity(activity -> exists.set(activity.getWindow().getDecorView().findViewWithTag(tag) != null)); return exists.get();
    }
    private boolean enabled(String tag) {
        if (host.getState() == Lifecycle.State.DESTROYED) return false;
        AtomicBoolean enabled = new AtomicBoolean(); host.onActivity(activity -> { View view = activity.getWindow().getDecorView().findViewWithTag(tag); enabled.set(view != null && view.isEnabled()); }); return enabled.get();
    }
    private String textOf(String tag) {
        if (tag.startsWith("photo-review-amount-") && !hasTag(tag)) expandItem(Integer.parseInt(tag.substring("photo-review-amount-".length())));
        AtomicReference<String> value = new AtomicReference<>(); host.onActivity(activity -> value.set(((TextView) activity.getWindow().getDecorView().findViewWithTag(tag)).getText().toString())); return value.get();
    }
    private void setAmount(String tag, String text) {
        if (!hasTag(tag)) expandItem(Integer.parseInt(tag.substring("photo-review-amount-".length())));
        host.onActivity(activity -> ((EditText) activity.getWindow().getDecorView().findViewWithTag(tag)).setText(text));
    }
    private int taggedCount(String tag) {
        AtomicInteger count = new AtomicInteger(); host.onActivity(activity -> count.set(taggedCount(activity.getWindow().getDecorView(), tag))); return count.get();
    }
    private static int taggedCount(View view, String tag) {
        int count = tag.equals(view.getTag()) ? 1 : 0;
        if (view instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++) count += taggedCount(((ViewGroup) view).getChildAt(i), tag);
        return count;
    }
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
            File directory = context.getExternalFilesDir(null); assertNotNull(directory);
            try (FileOutputStream output = new FileOutputStream(new File(directory, name))) {
                widget.draw(new Canvas(screenshot)); assertTrue(screenshot.compress(Bitmap.CompressFormat.PNG, 100, output));
            } catch (Exception failure) { throw new AssertionError("Synthetic widget capture failed", failure); }
            finally { screenshot.recycle(); }
        });
    }
    private static PhotoMealFragment photoFragment(PhotoMealActivity activity) {
        return (PhotoMealFragment) activity.getSupportFragmentManager().findFragmentByTag(PhotoMealFragment.TAG);
    }
    private static Object draft(PhotoMealActivity activity) throws Exception { Field field = PhotoMealFragment.class.getDeclaredField("state"); field.setAccessible(true); return field.get(photoFragment(activity)); }
    private static void attemptHiddenSave(PhotoMealActivity activity) throws Exception {
        assertNull("Unconfirmed or empty reviews must not present a save action", activity.getWindow().getDecorView().findViewWithTag("photo-save"));
        Object state = draft(activity);
        Method save = state.getClass().getDeclaredMethod("save", HealthGateway.class); save.setAccessible(true);
        // Hiding the button is presentation only: the draft must independently reject an invalid save.
        save.invoke(state, HealthGateway.get(activity));
    }
    private static FoodPhotoReview review(PhotoMealActivity activity) throws Exception {
        Object state = draft(activity); Field field = state.getClass().getDeclaredField("review"); field.setAccessible(true);
        return (FoodPhotoReview) field.get(state);
    }
    private static BottomSheetDialog searchDialog(PhotoMealActivity activity) throws Exception { Field field = PhotoMealFragment.class.getDeclaredField("searchDialog"); field.setAccessible(true); return (BottomSheetDialog) field.get(photoFragment(activity)); }
    private static void await(BooleanSupplier ready, String message) {
        long end = SystemClock.uptimeMillis() + 10_000;
        do { if (ready.getAsBoolean()) return; SystemClock.sleep(75); } while (SystemClock.uptimeMillis() < end); fail(message);
    }
    private String detections() {
        if (malformedAnalysis) return "{\"detections\":[{\"detectedName\":\"김치\",\"confidence\":\"HIGH\",\"candidates\":{}}]}";
        if (allUnmatched) return "{\"detections\":[{\"detectedName\":\"김치\",\"confidence\":\"HIGH\",\"candidates\":[]}]}";
        if (duplicateSelections) return "{\"detections\":[{\"detectedName\":\"첫 번째 인식\",\"confidence\":\"HIGH\",\"candidates\":["
                + candidate(7, "Synthetic rice", "g", 210) + "]},{\"detectedName\":\"두 번째 인식\",\"confidence\":\"LOW\",\"candidates\":["
                + candidate(7, "Synthetic rice", "g", 210) + "]}]}";
        if (decimalDefaults) {
            JsonObject first = JsonParser.parseString(candidate(99, "첫 DB 후보", "ml", 250)).getAsJsonObject();
            first.addProperty("servingWeight", new java.math.BigDecimal("250.50"));
            JsonObject second = JsonParser.parseString(candidate(7, "다른 DB 후보", "g", 161)).getAsJsonObject();
            second.addProperty("baseAmount", new java.math.BigDecimal("80.50")); second.addProperty("calories", 80);
            second.addProperty("carbohydrate", 12); second.addProperty("protein", 4); second.addProperty("fat", 1);
            JsonArray candidates = new JsonArray(); candidates.add(first); candidates.add(second);
            JsonObject detection = new JsonObject(); detection.addProperty("detectedName", "종류 미정 검사 음식");
            detection.addProperty("confidence", "LOW"); detection.add("candidates", candidates);
            detection.addProperty("selectionStatus", "TYPE_REQUIRED"); detection.addProperty("canonicalFoodId", "fixture-family");
            detection.add("suggestedFoodMasterId", com.google.gson.JsonNull.INSTANCE);
            detection.addProperty("referenceBasis", "음식 종류나 조리법을 직접 선택해 주세요.");
            detection.addProperty("catalogPolicyVersion", "reviewed-food-identities-2026-11-07-v1");
            detection.addProperty("selectionRequired", true); JsonArray choices = new JsonArray();
            for (int i = 0; i < 2; i++) {
                JsonObject choice = new JsonObject(); choice.addProperty("canonicalFoodId", i == 0 ? "fixture-first" : "fixture-second");
                choice.addProperty("label", i == 0 ? "첫 DB 후보" : "다른 DB 후보"); JsonArray ids = new JsonArray(); ids.add(i == 0 ? 99 : 7);
                choice.add("candidateIds", ids); choice.add("suggestedFoodMasterId", com.google.gson.JsonNull.INSTANCE); choices.add(choice);
            }
            detection.add("choices", choices); JsonArray detections = new JsonArray(); detections.add(detection);
            JsonObject unmatchedFood = new JsonObject(); unmatchedFood.addProperty("detectedName", "일치 후보 없음");
            unmatchedFood.addProperty("confidence", "HIGH"); unmatchedFood.add("candidates", new JsonArray()); detections.add(unmatchedFood);
            JsonObject response = new JsonObject(); response.add("detections", detections); return response.toString();
        }
        if (tenItems) {
            JsonArray detections = new JsonArray();
            for (int i = 0; i < 10; i++) {
                JsonObject detection = new JsonObject(); String name = "확인 음식 " + (i + 1);
                detection.addProperty("detectedName", name); detection.addProperty("confidence", "HIGH");
                JsonArray candidates = new JsonArray(); candidates.add(JsonParser.parseString(candidate(20 + i, name, "g", 110 + i * 10)));
                detection.add("candidates", candidates); detections.add(detection);
            }
            JsonObject reply = new JsonObject(); reply.add("detections", detections); return reply.toString();
        }
        if (longNameItem) {
            String name = "닭가슴살과 여러 가지 채소를 곁들인 오븐구이 샐러드";
            return "{\"detections\":[{\"detectedName\":\"" + name + "\",\"confidence\":\"HIGH\",\"candidates\":["
                    + candidate(30, name, "g", 200) + "," + candidate(31, name, "g", 250) + "]}]}";
        }
        if (eggItem) return "{\"detections\":[{\"detectedName\":\"계란\",\"confidence\":\"HIGH\",\"preparationRequired\":true,\"candidates\":["
                + candidate(9, "삶은 달걀", "g", 50) + "," + candidate(10, "달걀 프라이", "g", 50) + "]}]}";
        return "{\"detections\":[{\"detectedName\":\"Synthetic rice\",\"confidence\":\"" + firstConfidence + "\",\"candidates\":[" + candidate(7, "Synthetic rice", "g", 210)
                + (ambiguousNutrition ? "," + candidate(12, "Synthetic rice", "g", 100) : "") + "]}"
                + (lowItem ? ",{\"detectedName\":\"" + (unmatched ? "김치" : "Synthetic soup") + "\",\"confidence\":\"" + secondConfidence + "\",\"candidates\":[" + (unmatched ? "" : candidate(8, "Synthetic soup", "ml", 150)) + "]}" : "") + "]}";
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
