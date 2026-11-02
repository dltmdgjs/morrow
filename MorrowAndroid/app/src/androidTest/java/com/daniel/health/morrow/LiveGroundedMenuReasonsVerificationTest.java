package com.daniel.health.morrow;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.lifecycle.ActivityLifecycleCallback;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;
import com.daniel.health.morrow.data.NearbyLocationConsent;
import com.daniel.health.morrow.data.NearbySearchRadius;
import com.daniel.health.morrow.remote.HealthGateway;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import org.junit.Assume;
import org.junit.Test;
import org.junit.runner.RunWith;
import static com.daniel.health.morrow.LiveBoundMenuPersonalizationVerificationTest.*;
import static org.junit.Assert.*;

/**
 * Opt-in real, normal-app GPS search for grounded menu reasons. Exactly one default-radius search,
 * no retries or radius expansion. The separately approved external GPS guard owns restoration.
 * Existing session, permissions and both purpose/location agreements are read, never granted.
 * Does not open Main/Live, create missions/plans, sign in/out, or write health records.
 * Own records are read only into memory. The JSON report contains closed statuses/counts/booleans,
 * never Google names/IDs/coordinates, menu text, own record values, credentials or provider bodies.
 * Explicit screenshotsApproved=true allows at most three actual-screen PNGs in app-private files.
 */
@RunWith(AndroidJUnit4.class)
public final class LiveGroundedMenuReasonsVerificationTest {
    public static final String REPORT = "live-grounded-menu-reasons-verification.json";
    private static final Set<String> SCREENSHOTS = Set.of("grounded-reason-overview.png",
            "grounded-reason-card.png", "grounded-reason-menu.png");
    private final JsonObject report = new JsonObject();
    private final Set<String> captured = new LinkedHashSet<>();
    private ActivityScenario<NearbyRestaurantsActivity> host;
    private Context context;
    private boolean screenshotsApproved;
    private String checkpoint = "PRECONDITIONS";

    @Test public void existingAccountSearchesOnceAndShowsGroundedReasonsWithoutChangingRecords() throws Exception {
        Bundle args = InstrumentationRegistry.getArguments();
        Assume.assumeTrue("Separate explicit approval is required for real providers and existing own records",
                "true".equalsIgnoreCase(args.getString("verifyLiveGroundedReasons", "false")));
        screenshotsApproved = "true".equalsIgnoreCase(args.getString("screenshotsApproved", "false"));
        boolean requireExerciseAwareReasons = "true".equalsIgnoreCase(args.getString("requireExerciseAwareReasons", "false"));
        final double expectedLatitude, expectedLongitude;
        try {
            expectedLatitude = Double.parseDouble(args.getString("expectedPublicLatitude", "NaN"));
            expectedLongitude = Double.parseDouble(args.getString("expectedPublicLongitude", "NaN"));
        } catch (NumberFormatException invalid) { throw new AssertionError("Approved public test location must be explicit and valid"); }
        assertTrue("Only an explicit valid approved public test location is allowed",
                NearbyRestaurantsActivity.Place.validCoordinates(expectedLatitude, expectedLongitude));
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("Only the existing normal app is allowed", "com.daniel.health.morrow", context.getPackageName());
        assertTrue("The existing development setup and Maps are required", BuildConfig.DEBUG
                && BuildConfig.MEAL_GUIDANCE_ENABLED && BuildConfig.MAPS_CONFIGURED
                && "http://10.0.2.2:8080/".equals(BuildConfig.API_BASE_URL));
        assertTrue("An existing location agreement is required", new NearbyLocationConsent(context).isGranted());
        assertTrue("Existing location permission is required; never request it", hasLocationPermission());
        Identity before = readOnlyIdentity(context);
        assertEquals("The existing automatic purpose agreement must already be current",
                HealthGateway.MEAL_GUIDANCE_CONSENT_VERSION, before.mealGuidanceConsentVersion);
        HealthGateway api = HealthGateway.get(context);
        assertTrue("An existing account is required; never create or recover one", api.hasSession()
                && before.memberId == api.memberId() && api.hasMealGuidanceConsent());
        BooleanSupplier session = api.sessionValidity();
        boolean manualConsent = api.hasMenuComparisonConsent();
        String recordsBefore = recordFingerprint(api);
        LiveDiningPersonalizationEvidence evidence = LiveDiningPersonalizationEvidence.capture(api);
        AtomicBoolean unrelatedActivity = new AtomicBoolean();
        ActivityLifecycleCallback observer = (activity, stage) -> {
            if ((stage == Stage.CREATED || stage == Stage.STARTED || stage == Stage.RESUMED)
                    && (activity instanceof MainActivity || activity instanceof LiveActivity
                    || activity instanceof WelcomeActivity || activity instanceof AuthActivity)) unrelatedActivity.set(true);
        };
        ActivityLifecycleMonitorRegistry.getInstance().addLifecycleCallback(observer);
        report.addProperty("mode", "HUMAN_APPROVED_SINGLE_GPS_GROUNDED_REASONS");
        report.addProperty("healthRecordWritesIssuedByTest", 0);
        report.addProperty("deviceLocationChangesIssuedByTest", 0);
        report.addProperty("loginLogoutOrConsentChangesIssuedByTest", 0);
        report.addProperty("searchActionsIssuedByTest", 0);
        report.addProperty("screenshotsApproved", screenshotsApproved);
        report.addProperty("exerciseAwareReasonsRequired", requireExerciseAwareReasons);
        boolean technicalPassed = false;
        boolean preserved = false;
        try {
            checkpoint = "ONE_NORMAL_GPS_SEARCH";
            host = ActivityScenario.launch(new Intent(context, NearbyRestaurantsActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
            report.addProperty("searchActionsIssuedByTest", 1);
            awaitResults();
            checkpoint = "OBSERVE_REAL_EXPLANATIONS";
            AtomicReference<JsonObject> proof = new AtomicReference<>();
            host.onActivity(activity -> {
                NearbyRestaurantsActivity.NearbyState state = state(activity);
                assertEquals("The actual untouched radius must remain 1.5 km", NearbySearchRadius.DEFAULT_METERS, state.requestRadiusMeters);
                report.addProperty("radiusMeters", state.requestRadiusMeters);
                boolean approvedLocation = Math.abs(state.latitude - expectedLatitude) < 0.0005
                        && Math.abs(state.longitude - expectedLongitude) < 0.0005;
                report.addProperty("approvedPublicLocationMatched", approvedLocation);
                assertTrue("The actual GPS search must use the approved temporary public area", approvedLocation);
                report.addProperty("searchRevision", state.revision);
                report.addProperty("stage", safeStatus(state.stage.name()));
                report.addProperty("restaurantCount", state.result.places.size());
                report.addProperty("mealGuidanceStatus", safeStatus(state.result.mealGuidance.status));
                report.addProperty("menuPersonalizationStatus", safeStatus(state.result.menuPersonalization.status));
                report.addProperty("personalizedOrder", "PERSONALIZED_MENU_CHOICES".equals(state.result.ranking));
                JsonObject rawEvidence = evidence.observe(state.result);
                LiveDiningPersonalizationEvidence.assertSafe(rawEvidence);
                report.add("selectedEvidenceAudit", rawEvidence);
                proof.set(evidence.observeGroundedReasons(state.result));
            });
            report.add("groundedExplanationAudit", proof.get());
            assertTrue("Actual recommendation aggregates must match the existing read-only profile and records",
                    proof.get().get("ownGoalAndRecordAggregatesMatch").getAsBoolean());
            // Preserve a useful actual screen even if AI returned a valid empty outcome or failed.
            scrollToTop(); capture("grounded-reason-overview.png");
            checkpoint = "ACTUAL_CARD_AND_MENU_PRESENTATION";
            captureSelectedCardAndMenu();
            int selected = proof.get().get("selectedMenuCount").getAsInt();
            if (selected > 0) assertTrue("Every selected explanation must match the actual record/menu relationship, not placeholders",
                    proof.get().get("allSelectedExplanationsMatchOwnRecords").getAsBoolean());
            if (requireExerciseAwareReasons) assertTrue(
                    "Actual own exercise name, duration, recorded estimated burn and menu contribution must all be verified",
                    proof.get().get("todayExerciseAvailable").getAsBoolean()
                            && proof.get().get("verifiedExerciseMenuRelationshipCount").getAsInt() > 0
                            && report.has("selectedExerciseAwareExplanationActuallyDisplayed")
                            && report.get("selectedExerciseAwareExplanationActuallyDisplayed").getAsBoolean());
            String status = report.get("menuPersonalizationStatus").getAsString();
            report.addProperty("qualityOutcome", proof.get().get("verifiedExerciseMenuRelationshipCount").getAsInt() > 0
                    ? "EXERCISE_NAME_DURATION_BURN_AND_OFFICIAL_MENU_RELATIONSHIP"
                    : proof.get().get("verifiedGoalFoodRelationshipCount").getAsInt() > 0
                    ? "GOAL_AND_FOOD_TO_OFFICIAL_NUTRIENT_RELATIONSHIP"
                    : proof.get().get("verifiedMenuNameAlternativeCount").getAsInt() > 0 ? "ACTUAL_FOOD_NAME_ALTERNATIVE_ONLY"
                    : proof.get().get("honestInformationLimitedCount").getAsInt() > 0 ? "INSUFFICIENT_COMPARISON_INFORMATION"
                    : "NO_SELECTED_MENU_RELATIONSHIP");
            assertFalse("Provider unavailability is not a successful real AI explanation check", "UNAVAILABLE".equals(status));
            assertFalse("Only Nearby may run; unrelated screens can initiate mission work", unrelatedActivity.get());
            technicalPassed = true;
        } catch (Exception | AssertionError unavailable) {
            // Do not include assertion values, provider errors or own record contents in logs.
            report.addProperty("verificationFailureObserved", true);
            captureFailureOverview();
        } finally {
            try {
                boolean account = session.getAsBoolean() && before.sameSession(readOnlyIdentity(context));
                boolean location = new NearbyLocationConsent(context).isGranted() && hasLocationPermission();
                boolean consents = manualConsent == api.hasMenuComparisonConsent() && api.hasMealGuidanceConsent()
                        && before.mealGuidanceConsentVersion == readOnlyIdentity(context).mealGuidanceConsentVersion;
                boolean records = recordsBefore.equals(recordFingerprint(api));
                report.addProperty("sameAccountAndSession", account);
                report.addProperty("locationAgreementAndPermissionPreserved", location);
                report.addProperty("purposeAndManualConsentsPreserved", consents);
                report.addProperty("recentSevenDayHealthRecordsUnchanged", records);
                report.addProperty("preservationChecksCompleted", true);
                preserved = account && location && consents && records && !unrelatedActivity.get();
            } catch (Exception | AssertionError unavailable) {
                report.addProperty("preservationChecksCompleted", false);
            }
            report.addProperty("unrelatedMainOrLiveOpened", unrelatedActivity.get());
            report.addProperty("actualScreenScreenshotCount", captured.size());
            report.addProperty("overviewScreenshotCaptured", captured.contains("grounded-reason-overview.png"));
            report.addProperty("cardScreenshotCaptured", captured.contains("grounded-reason-card.png"));
            report.addProperty("menuScreenshotCaptured", captured.contains("grounded-reason-menu.png"));
            report.addProperty("technicalJourneyPassed", technicalPassed);
            report.addProperty("passed", technicalPassed && preserved);
            report.addProperty("lastCheckpoint", checkpoint);
            try { writePrivateReport(); }
            finally {
                ActivityLifecycleMonitorRegistry.getInstance().removeLifecycleCallback(observer);
                if (host != null) host.close();
            }
        }
        assertTrue("Actual grounded-reason verification did not pass; inspect only its safe private report", technicalPassed && preserved);
    }

    private void awaitResults() {
        long until = SystemClock.uptimeMillis() + 60_000;
        do {
            AtomicReference<String> stage = new AtomicReference<>();
            host.onActivity(activity -> {
                String current = safeStatus(state(activity).stage.name()); stage.set(current);
                report.addProperty("stage", current);
            });
            if ("RESULTS".equals(stage.get())) return;
            if (List.of("ERROR", "UNAUTHORIZED", "DENIED", "LOCATION_OFF", "TIMEOUT", "STOPPED").contains(stage.get()))
                throw new AssertionError("The one actual GPS search did not reach results");
            SystemClock.sleep(250);
        } while (SystemClock.uptimeMillis() < until);
        throw new AssertionError("The one actual GPS search exceeded its bounded wait");
    }

    private void captureSelectedCardAndMenu() throws Exception {
        final int[] desired = {-1};
        final String[] menuRef = {null};
        host.onActivity(activity -> {
            NearbyRestaurantsActivity.NearbyState state = state(activity);
            for (int index = 0; index < state.result.places.size(); index++) {
                NearbyRestaurantsActivity.Place place = state.result.places.get(index);
                if (desired[0] < 0) desired[0] = index;
                for (NearbyRestaurantsActivity.Menu menu : place.menus) {
                    NearbyRestaurantsActivity.MenuComparisonRanking ranking = state.result.menuPersonalization.forRef(menu.comparisonRef);
                    if (ranking != null && ranking.explanation != null && "RECORD_MENU_GUIDANCE".equals(place.recommendationBasis)) {
                        if (menuRef[0] == null || exerciseAware(ranking.explanation.type)) {
                            desired[0] = index; menuRef[0] = menu.comparisonRef;
                        }
                        if (exerciseAware(ranking.explanation.type)) return;
                    }
                }
            }
        });
        if (desired[0] < 0) return;
        while (selectedIndex() != desired[0]) {
            int previous = selectedIndex();
            host.onActivity(activity -> {
                View deck = find(activity.getWindow().getDecorView(), view -> "restaurant-swipe-deck".equals(view.getTag()));
                assertNotNull("The real card deck must remain available", deck);
                assertTrue("Only normal card navigation is allowed", deck.performAccessibilityAction(
                        previous < desired[0] ? AccessibilityNodeInfo.ACTION_SCROLL_FORWARD : AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD, null));
            });
            await(() -> selectedIndex() != previous, 5_000, "Actual card navigation did not settle");
        }
        host.onActivity(activity -> {
            View root = activity.getWindow().getDecorView();
            View card = find(root, view -> "restaurant-swipe-card".equals(view.getTag()));
            assertNotNull("The actual selected card must exist", card);
            scrollViewToTop(root, card);
        });
        capture("grounded-reason-card.png");
        final AtomicBoolean menuVisible = new AtomicBoolean();
        final AtomicBoolean explanationVisible = new AtomicBoolean();
        final AtomicBoolean exerciseExplanationVisible = new AtomicBoolean();
        host.onActivity(activity -> {
            NearbyRestaurantsActivity.NearbyState state = state(activity);
            if (state.selected == null || state.selected.menus.isEmpty()) return;
            NearbyRestaurantsActivity.Menu target = state.selected.menus.get(0);
            if (menuRef[0] != null) for (NearbyRestaurantsActivity.Menu menu : state.selected.menus)
                if (menuRef[0].equals(menu.comparisonRef)) { target = menu; break; }
            View root = activity.getWindow().getDecorView();
            String name = target.name;
            View title = find(root, view -> view instanceof TextView && name.contentEquals(((TextView) view).getText()));
            assertNotNull("The actual menu name must be displayed", title);
            View item = title.getParent() instanceof View ? (View) title.getParent() : null;
            assertNotNull("The actual menu item must exist", item);
            NearbyRestaurantsActivity.MenuComparisonRanking ranking = state.result.menuPersonalization.forRef(target.comparisonRef);
            if (ranking != null && ranking.explanation != null) {
                View why = find(item, view -> "menu-personalization-explanation".equals(view.getTag()));
                if (why == null) why = find(root, view -> "menu-personalization-explanation".equals(view.getTag())
                        && find(view, child -> child instanceof TextView
                        && ranking.explanation.summary.contentEquals(((TextView) child).getText())) != null);
                assertNotNull("The new relationship explanation must be displayed before raw facts", why);
                View summary = find(why, view -> view instanceof TextView && ranking.explanation.summary.contentEquals(((TextView) view).getText()));
                assertNotNull("The exact actual validated explanation must be rendered", summary);
                assertNotNull("Original facts must remain accessible through details", find(item,
                        view -> "menu-personalization-details".equals(view.getTag())));
                for (String caution : ranking.explanation.tradeoffs) assertNull("Comparison caveats belong only in details",
                        find(why, view -> view instanceof TextView && caution.contentEquals(((TextView) view).getText())));
                for (String detail : ranking.explanation.details) assertNull("Calculations belong only in details",
                        find(why, view -> view instanceof TextView && detail.contentEquals(((TextView) view).getText())));
                explanationVisible.set(true);
                exerciseExplanationVisible.set(exerciseAware(ranking.explanation.type));
            }
            menuVisible.set(true); scrollViewToTop(root, item);
        });
        report.addProperty("selectedMenuActuallyDisplayed", menuVisible.get());
        report.addProperty("selectedGroundedExplanationActuallyDisplayed", explanationVisible.get());
        report.addProperty("selectedExerciseAwareExplanationActuallyDisplayed", exerciseExplanationVisible.get());
        if (menuVisible.get()) capture("grounded-reason-menu.png");
    }

    private int selectedIndex() { final int[] index = {-1}; host.onActivity(activity -> index[0] = state(activity).selectedIndex()); return index[0]; }
    private static boolean exerciseAware(String type) { return "ACTIVITY_PROTEIN_PLAN".equals(type) || "ACTIVITY_CALORIE_PLAN".equals(type); }
    private boolean hasLocationPermission() {
        return context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
                || context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }
    private void scrollToTop() {
        host.onActivity(activity -> { View scroll = find(activity.getWindow().getDecorView(), view -> view instanceof ScrollView);
            if (scroll instanceof ScrollView) ((ScrollView) scroll).scrollTo(0, 0); });
    }
    private static void scrollViewToTop(View root, View target) {
        ScrollView scroll = (ScrollView) find(root, view -> view instanceof ScrollView);
        assertNotNull("The actual search viewport must exist", scroll);
        int[] targetPosition = new int[2], viewport = new int[2];
        target.getLocationOnScreen(targetPosition); scroll.getLocationOnScreen(viewport);
        scroll.scrollBy(0, targetPosition[1] - viewport[1]);
    }
    private void captureFailureOverview() {
        if (host == null || !screenshotsApproved || captured.contains("grounded-reason-overview.png")) return;
        try { scrollToTop(); capture("grounded-reason-overview.png"); }
        catch (Exception | AssertionError unavailable) { report.addProperty("failureScreenshotUnavailable", true); }
    }
    private void capture(String filename) throws Exception {
        if (!screenshotsApproved || captured.contains(filename)) return;
        assertTrue("Only the three explicitly approved filenames are allowed", SCREENSHOTS.contains(filename) && captured.size() < 3);
        InstrumentationRegistry.getInstrumentation().waitForIdleSync(); SystemClock.sleep(450);
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        host.onActivity(activity -> assertTrue("Only the focused actual Nearby screen may be captured",
                activity.hasWindowFocus() && !activity.isFinishing() && !activity.isDestroyed()));
        Bitmap image = InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot();
        assertNotNull("The actual approved screenshot must be available", image);
        try {
            assertTrue("The actual-screen bitmap must be bounded", image.getWidth() > 0 && image.getHeight() > 0
                    && image.getWidth() <= 4096 && image.getHeight() <= 8192
                    && (long) image.getWidth() * image.getHeight() <= 16_777_216L);
            try (FileOutputStream stream = new FileOutputStream(new File(context.getFilesDir(), filename))) {
                assertTrue("The approved actual screen must save privately", image.compress(Bitmap.CompressFormat.PNG, 100, stream));
            }
            captured.add(filename);
        } finally { image.recycle(); }
    }
    private void writePrivateReport() throws Exception {
        try (FileOutputStream stream = new FileOutputStream(new File(context.getFilesDir(), REPORT))) {
            stream.write(new GsonBuilder().setPrettyPrinting().create().toJson(report).getBytes(StandardCharsets.UTF_8));
        }
    }
}
