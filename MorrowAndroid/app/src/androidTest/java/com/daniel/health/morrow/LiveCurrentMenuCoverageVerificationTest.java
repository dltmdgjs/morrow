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
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import org.junit.Assume;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;
import static com.daniel.health.morrow.LiveBoundMenuPersonalizationVerificationTest.*;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.action.ViewActions.scrollTo;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static androidx.test.espresso.matcher.ViewMatchers.withId;

/**
 * Human-approved, opt-in normal current-GPS journey using the existing authenticated debug app.
 * Pass verifyLiveCurrentMenuCoverage=true, comma-separated expectedBrandIds, and same-order
 * reviewedBrandAliases groups separated by semicolons (aliases within a group use |). These
 * explicitly reviewed aliases check the server's BRAND_STANDARD/brandId contract; no branch
 * identity or actual on-site menu availability is inferred or claimed.
 * Optional comma-separated newlyAddedBrandIds require at least one actual personalized card
 * from that subset, and inspect every returned card in that subset, including discovery cards.
 * Explicit requireNewBrandPersonalizedCard=false instead requires a factual new-brand menu
 * card plus a personalized card from any reviewed brand. Actual new-brand selections remain
 * separately reported and are never forced to satisfy a test.
 * Launches only Nearby, lets its normal GPS acquisition run, then changes the real radius bar to
 * 3 km once. Optional additionalRadiusMeters=100/300/500 checks a smaller real UI radius.
 * temporaryGpsScenario=true labels an externally human-approved temporary emulator fix; this
 * verifier itself never changes GPS, grants consent/permission, signs in/out or writes records.
 * The existing v2 and location agreements must already be valid. No synthetic transport is used.
 * Stores only a safe status/count/preservation report. Google search result names, addresses,
 * place identifiers, coordinates and response bodies are never written to diagnostic files.
 * Optional requireRecordedFoodAndExercise=true requires the separate evidence opt-in and
 * proves actual food/exercise evidence was selected, not merely present in the profile snapshot.
 * Optional screenshotsApproved=true saves three explicitly approved actual-screen PNGs in
 * app-private files only; they are visual evidence, not the closed diagnostic JSON report.
 */
@RunWith(AndroidJUnit4.class)
public final class LiveCurrentMenuCoverageVerificationTest {
    public static final String REPORT = "live-current-menu-coverage-verification.json";
    public static final String EXPANDED_REPORT = "live-expanded-brand-menu-coverage-verification.json";
    public static final String PREFLIGHT_REPORT = "live-dining-preconditions-verification.json";
    private static final long WAIT_MS = 60_000;
    private final JsonObject report = new JsonObject();
    private final JsonArray searches = new JsonArray();
    private final Map<String, Set<String>> reviewedBrands = new LinkedHashMap<>();
    private final Set<String> newlyAddedBrands = new LinkedHashSet<>();
    private final Map<String, Integer> newBrandDiscoveries = new LinkedHashMap<>();
    private final Map<String, Integer> newBrandMenuCardChecks = new LinkedHashMap<>();
    private final Map<String, Integer> newBrandPersonalizedCardChecks = new LinkedHashMap<>();
    private Context context;
    private HealthGateway api;
    private LiveDiningPersonalizationEvidence personalizationEvidence;
    private double expectedPublicLatitude = Double.NaN, expectedPublicLongitude = Double.NaN;
    private ActivityScenario<NearbyRestaurantsActivity> host;
    private Observation last;
    private boolean anyPersonalizedCardVerified;
    private boolean anyBrandStandardPersonalizedCardVerified;
    private boolean anyNewBrandPersonalizedCardVerified;
    private int nutritionSelectionsObserved, menuNameSelectionsObserved;
    private int nutritionSelectionUiChecks, menuNameSelectionUiChecks;
    private int publishedNutritionMenuUiChecks, unpublishedNutritionMenuUiChecks;
    private boolean requireRecordedFoodAndExercise, screenshotsApproved, requireNewBrandPersonalizedCard = true;
    private boolean goalSelectedByMenu, goalSelectedByMeal, foodSelectedByMenu, foodSelectedByMeal,
            exerciseSelectedByMenu, exerciseSelectedByMeal;
    private boolean overviewScreenshotCaptured, cardScreenshotCaptured, menuScreenshotCaptured;
    private boolean newBrandCardScreenshotIsPersonalized;
    private int screenshotCount;
    private String checkpoint = "PRECONDITIONS";

    /** Read-only local preflight: no gateway, activity, GPS request, permission or consent change. */
    @Test public void verifyExistingDiningPreconditionsWithoutNetworkOrNavigation() throws Exception {
        Assume.assumeTrue("Explicit local preflight opt-in is required", "true".equalsIgnoreCase(
                InstrumentationRegistry.getArguments().getString("verifyDiningPreconditions", "false")));
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        JsonObject result = new JsonObject();
        boolean normalApp = "com.daniel.health.morrow".equals(context.getPackageName());
        boolean developmentApi = "http://10.0.2.2:8080/".equals(BuildConfig.API_BASE_URL);
        boolean locationConsent = new NearbyLocationConsent(context).isGranted();
        boolean permission = hasLocationPermission();
        boolean readableSession = false, currentPurposeConsent = false;
        try {
            Identity existing = readOnlyIdentity(context);
            readableSession = existing.memberId > 0 && existing.sessionKey != null
                    && !existing.sessionKey.isEmpty() && existing.refreshExpiresAt > System.currentTimeMillis();
            currentPurposeConsent = existing.mealGuidanceConsentVersion == HealthGateway.MEAL_GUIDANCE_CONSENT_VERSION;
        } catch (AssertionError unavailable) {
            // Never recover/create a secure key or disclose the envelope or exception contents.
        }
        boolean ready = normalApp && BuildConfig.DEBUG && developmentApi && BuildConfig.MEAL_GUIDANCE_ENABLED
                && BuildConfig.MAPS_CONFIGURED && locationConsent && permission && readableSession && currentPurposeConsent;
        result.addProperty("mode", "LOCAL_READ_ONLY_DINING_PREFLIGHT");
        result.addProperty("normalDevelopmentApp", normalApp);
        result.addProperty("debugBuild", BuildConfig.DEBUG);
        result.addProperty("developmentApiConfigured", developmentApi);
        result.addProperty("mealGuidanceBuildEnabled", BuildConfig.MEAL_GUIDANCE_ENABLED);
        result.addProperty("mapsConfigured", BuildConfig.MAPS_CONFIGURED);
        result.addProperty("locationConsentGranted", locationConsent);
        result.addProperty("foregroundLocationPermissionGranted", permission);
        result.addProperty("existingSessionReadableAndRefreshValid", readableSession);
        result.addProperty("currentAutomaticPurposeConsent", currentPurposeConsent);
        result.addProperty("readyForOptInLiveVerification", ready);
        result.addProperty("serverRequestsIssuedByTest", 0);
        result.addProperty("locationRequestsIssuedByTest", 0);
        result.addProperty("healthRecordWritesIssuedByTest", 0);
        result.addProperty("navigationActionsIssuedByTest", 0);
        result.addProperty("consentOrPermissionChangesIssuedByTest", 0);
        writePrivateJson(PREFLIGHT_REPORT, result);
        assertTrue("Local dining preconditions are not all satisfied; only safe booleans were recorded", ready);
    }

    /** Read-only fixture scoping: returns only an input slot, never the secure identity or member ID. */
    @Test public void verifyExistingFixtureOwnerWithoutNetwork() {
        Bundle arguments = InstrumentationRegistry.getArguments();
        Assume.assumeTrue("Explicit read-only fixture-owner opt-in is required", "true".equalsIgnoreCase(
                arguments.getString("verifyFixtureOwner", "false")));
        Context app = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("Only the existing normal app is allowed", "com.daniel.health.morrow", app.getPackageName());
        assertTrue("Only the existing debug development configuration is allowed", BuildConfig.DEBUG
                && "http://10.0.2.2:8080/".equals(BuildConfig.API_BASE_URL));
        String supplied = arguments.getString("fixtureOwnerCandidates", "");
        assertTrue("A bounded list of existing fixture-owner candidates is required",
                !supplied.isEmpty() && supplied.length() <= 2100);
        String[] candidates = supplied.split(",", -1);
        assertTrue("At most one hundred owner candidates are allowed", candidates.length > 0 && candidates.length <= 100);
        Set<Long> distinct = new LinkedHashSet<>();
        long[] ids = new long[candidates.length];
        for (int index = 0; index < candidates.length; index++) {
            assertTrue("Fixture-owner candidates must be unique positive identifiers", candidates[index].matches("[1-9][0-9]{0,18}"));
            try { ids[index] = Long.parseLong(candidates[index]); }
            catch (NumberFormatException invalid) { throw new AssertionError("A fixture-owner candidate is invalid"); }
            assertTrue("Fixture-owner candidates must be unique positive identifiers", ids[index] > 0 && distinct.add(ids[index]));
        }
        Identity existing = readOnlyIdentity(app);
        assertEquals("The current purpose agreement must already be valid", HealthGateway.MEAL_GUIDANCE_CONSENT_VERSION,
                existing.mealGuidanceConsentVersion);
        int matched = -1;
        for (int index = 0; index < ids.length; index++) if (ids[index] == existing.memberId) matched = index;
        assertTrue("The existing account must match one supplied owner candidate", matched >= 0);
        Bundle result = new Bundle();
        result.putInt("fixtureOwnerCandidateIndex", matched);
        InstrumentationRegistry.getInstrumentation().sendStatus(0, result);
    }

    /** Opt-in restoration check only: reads one fresh GPS event, never changes the fix or calls an API. */
    @Test public void observeRestoredEmulatorGpsWithoutSearchOrHealthWrites() throws Exception {
        Assume.assumeTrue("Explicit restoration-only opt-in is required", "true".equalsIgnoreCase(
                InstrumentationRegistry.getArguments().getString("observeRestoredGps", "false")));
        Context app = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("com.daniel.health.morrow", app.getPackageName());
        assertTrue(BuildConfig.DEBUG);
        Assume.assumeTrue("Existing fine location permission is required; never request it",
                app.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED);
        Assume.assumeTrue(new NearbyLocationConsent(app).isGranted());
        AtomicBoolean suppressed = new AtomicBoolean();
        ActivityLifecycleCallback observer = (activity, stage) -> {
            if (stage == Stage.CREATED && activity instanceof NearbyRestaurantsActivity) {
                state((NearbyRestaurantsActivity) activity).initialSearchPending = false;
                suppressed.set(true);
            }
        };
        android.location.LocationManager locations = (android.location.LocationManager) app.getSystemService(Context.LOCATION_SERVICE);
        java.util.concurrent.CountDownLatch fresh = new java.util.concurrent.CountDownLatch(1);
        android.location.LocationListener listener = value -> fresh.countDown();
        ActivityScenario<NearbyRestaurantsActivity> display = null;
        ActivityLifecycleMonitorRegistry.getInstance().addLifecycleCallback(observer);
        try {
            display = ActivityScenario.launch(new Intent(app, NearbyRestaurantsActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
            assertTrue("Automatic search must be suppressed", suppressed.get());
            display.onActivity(activity -> {
                assertNull(state(activity).request);
                locations.requestLocationUpdates(android.location.LocationManager.GPS_PROVIDER, 0, 0, listener,
                        android.os.Looper.getMainLooper());
            });
            Bundle status = new Bundle(); status.putString("stream", "GPS_RESTORE_LISTENER_READY\n");
            InstrumentationRegistry.getInstrumentation().sendStatus(0, status);
            assertTrue("No fresh restoration GPS event observed", fresh.await(20, java.util.concurrent.TimeUnit.SECONDS));
            display.onActivity(activity -> assertNull("Restoration check must not issue searches", state(activity).request));
        } finally {
            InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> locations.removeUpdates(listener));
            ActivityLifecycleMonitorRegistry.getInstance().removeLifecycleCallback(observer);
            if (display != null) display.close();
        }
    }

    @Test public void currentGpsFindsReviewedMenusAndShowsTheirPersonalizedCardWithoutChangingRecords() throws Exception {
        Bundle arguments = InstrumentationRegistry.getArguments();
        Assume.assumeTrue("Real current-GPS/provider verification requires explicit human-approved opt-in",
                "true".equalsIgnoreCase(arguments.getString("verifyLiveCurrentMenuCoverage", "false")));
        parseReviewedBrands(arguments);
        boolean verifyEvidence = "true".equalsIgnoreCase(arguments.getString("verifyPersonalizationEvidence", "false"));
        requireRecordedFoodAndExercise = "true".equalsIgnoreCase(arguments.getString("requireRecordedFoodAndExercise", "false"));
        screenshotsApproved = "true".equalsIgnoreCase(arguments.getString("screenshotsApproved", "false"));
        requireNewBrandPersonalizedCard = !"false".equalsIgnoreCase(arguments.getString("requireNewBrandPersonalizedCard", "true"));
        assertTrue("Recorded-evidence verification requires the explicit read-only evidence opt-in",
                !requireRecordedFoodAndExercise || verifyEvidence);
        assertTrue("Approved new-brand screenshots require an explicit newly added brand allowlist",
                !screenshotsApproved || !newlyAddedBrands.isEmpty());
        String publicLatitude = arguments.getString("expectedPublicLatitude", "").trim();
        String publicLongitude = arguments.getString("expectedPublicLongitude", "").trim();
        if (!publicLatitude.isEmpty() || !publicLongitude.isEmpty()) {
            try { expectedPublicLatitude = Double.parseDouble(publicLatitude); expectedPublicLongitude = Double.parseDouble(publicLongitude); }
            catch (NumberFormatException invalid) { throw new AssertionError("Explicit public test coordinates are invalid"); }
            assertTrue("Explicit public test coordinates must be finite and in range",
                    NearbyRestaurantsActivity.Place.validCoordinates(expectedPublicLatitude, expectedPublicLongitude));
        }
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("Only the existing normal development app is allowed", "com.daniel.health.morrow", context.getPackageName());
        assertTrue("Normal debug and explicit guidance rollout are required", BuildConfig.DEBUG && BuildConfig.MEAL_GUIDANCE_ENABLED);
        assertTrue("The normal configured Maps surface is required", BuildConfig.MAPS_CONFIGURED);
        assertEquals("Only the existing development API is allowed", "http://10.0.2.2:8080/", BuildConfig.API_BASE_URL);
        Assume.assumeTrue("Existing location consent is required; this verifier never changes it", new NearbyLocationConsent(context).isGranted());
        Assume.assumeTrue("Existing foreground location permission is required; this verifier never requests it", hasLocationPermission());
        // Read existing key/envelope only, before production code can attempt session recovery.
        final Identity before = readOnlyIdentity(context);
        Assume.assumeTrue("Existing v2 agreement is required; old or declined consent is never upgraded",
                before.mealGuidanceConsentVersion == HealthGateway.MEAL_GUIDANCE_CONSENT_VERSION);
        api = HealthGateway.get(context);
        assertTrue("An existing authenticated account is required", api.hasSession() && before.memberId == api.memberId());
        Assume.assumeTrue("Existing automatic recommendation consent must already be valid", api.hasMealGuidanceConsent());
        final BooleanSupplier session = api.sessionValidity();
        final boolean manualConsent = api.hasMenuComparisonConsent();
        final String recordsBefore = recordFingerprint(api);
        if (verifyEvidence)
            personalizationEvidence = LiveDiningPersonalizationEvidence.capture(api);
        final AtomicBoolean unrelatedActivity = new AtomicBoolean();
        ActivityLifecycleCallback observer = (activity, stage) -> {
            if ((stage == Stage.CREATED || stage == Stage.STARTED || stage == Stage.RESUMED)
                    && (activity instanceof MainActivity || activity instanceof LiveActivity
                    || activity instanceof WelcomeActivity || activity instanceof AuthActivity)) unrelatedActivity.set(true);
        };
        ActivityLifecycleMonitorRegistry.getInstance().addLifecycleCallback(observer);
        boolean temporaryGps = "true".equalsIgnoreCase(arguments.getString("temporaryGpsScenario", "false"));
        report.addProperty("mode", temporaryGps ? "HUMAN_APPROVED_TEMPORARY_GPS_MENU_COVERAGE" : "HUMAN_APPROVED_CURRENT_GPS_MENU_COVERAGE");
        report.addProperty("temporaryGpsScenario", temporaryGps);
        report.addProperty("gpsAcquisitionE2E", true);
        report.addProperty("deviceLocationChangesIssuedByTest", 0);
        report.addProperty("healthRecordWritesIssuedByTest", 0);
        report.addProperty("loginLogoutRequestsIssuedByTest", 0);
        report.addProperty("consentOrPermissionChangesIssuedByTest", 0);
        report.addProperty("expectedReviewedBrandCount", reviewedBrands.size());
        report.addProperty("requestedNewBrandCount", newlyAddedBrands.size());
        report.addProperty("requireNewBrandPersonalizedCard", requireNewBrandPersonalizedCard);
        report.addProperty("newBrandPersonalizationRequired", !newlyAddedBrands.isEmpty() && requireNewBrandPersonalizedCard);
        report.addProperty("newBrandMenuPresentationRequired", !newlyAddedBrands.isEmpty());
        report.addProperty("searchActionsIssuedByTest", 0);
        report.add("searches", searches);
        boolean passed = false;
        try {
            checkpoint = "INITIAL_NORMAL_GPS_SEARCH";
            // Clears navigation history only. No app data, preference, location or session reset.
            host = ActivityScenario.launch(new Intent(context, NearbyRestaurantsActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
            report.addProperty("searchActionsIssuedByTest", 1);
            Observation first = awaitResult(0);
            assertEquals("The untouched screen must start with its normal search radius", NearbySearchRadius.DEFAULT_METERS, first.radiusMeters);
            if (screenshotsApproved) {
                scrollScreenToTop();
                captureActualScreen("live-candidate-fix-overview.png");
                overviewScreenshotCaptured = true;
            }
            observeAndCheck(first, "INITIAL_CURRENT_GPS");
            checkpoint = "REAL_RADIUS_BAR_3KM";
            host.onActivity(activity -> {
                View slider = find(activity.getWindow().getDecorView(), view -> "검색 반경 선택".equals(view.getContentDescription()));
                assertNotNull("The real radius bar must exist", slider);
                Bundle progress = new Bundle();
                progress.putFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, NearbySearchRadius.indexOf(3000));
                assertTrue("The radius bar must accept the normal UI action", slider.performAccessibilityAction(
                        AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.getId(), progress));
            });
            report.addProperty("searchActionsIssuedByTest", 2);
            Observation widened = awaitResult(first.revision);
            assertEquals("The selected 3 km radius must reach the actual request", 3000, widened.radiusMeters);
            observeAndCheck(widened, "RADIUS_3KM_CURRENT_GPS");
            String extra = arguments.getString("additionalRadiusMeters", "").trim();
            if (!extra.isEmpty()) {
                int extraRadius = Integer.parseInt(extra);
                assertTrue("Only explicit supported small-radius checks are allowed", extraRadius == 100 || extraRadius == 300 || extraRadius == 500);
                checkpoint = "REAL_ADDITIONAL_RADIUS_BAR";
                host.onActivity(activity -> {
                    View slider = find(activity.getWindow().getDecorView(), view -> "검색 반경 선택".equals(view.getContentDescription()));
                    assertNotNull("The actual radius bar must remain available", slider);
                    Bundle progress = new Bundle();
                    progress.putFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, NearbySearchRadius.indexOf(extraRadius));
                    assertTrue(slider.performAccessibilityAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.getId(), progress));
                });
                report.addProperty("searchActionsIssuedByTest", 3);
                Observation smaller = awaitResult(widened.revision);
                assertEquals(extraRadius, smaller.radiusMeters);
                observeAndCheck(smaller, "EXPLICIT_SMALL_RADIUS_CURRENT_GPS");
            }
            checkpoint = "ACTUAL_CURRENT_REGION_MENU_PERSONALIZATION";
            assertTrue("No reviewed connected-menu card produced an actual personalized selection in the current region", anyPersonalizedCardVerified);
            assertTrue("No brand-standard menu produced an actual personalized card in the current region", anyBrandStandardPersonalizedCardVerified);
            if (!newlyAddedBrands.isEmpty()) {
                assertTrue("A newly added brand must have a verified actual factual-menu card in the current region",
                        newBrandMenuCardChecks.values().stream().anyMatch(count -> count > 0));
                if (requireNewBrandPersonalizedCard)
                    assertTrue("No newly added brand produced an actual personalized card in the current region",
                            anyNewBrandPersonalizedCardVerified);
            }
            if (requireRecordedFoodAndExercise) {
                assertTrue("Actual food evidence must be selected by meal guidance or menu comparison",
                        foodSelectedByMenu || foodSelectedByMeal);
                assertTrue("Actual exercise evidence must be selected by meal guidance or menu comparison",
                        exerciseSelectedByMenu || exerciseSelectedByMeal);
            }
            if (screenshotsApproved) assertTrue("All three approved actual-screen captures must be saved",
                    overviewScreenshotCaptured && cardScreenshotCaptured && menuScreenshotCaptured && screenshotCount == 3);
            assertFalse("No unrelated screen may initiate additional AI or mission work", unrelatedActivity.get());
            passed = true;
        } finally {
            boolean preservationCompleted = false;
            boolean preservationOk = false;
            try {
                boolean account = session.getAsBoolean() && before.sameSession(readOnlyIdentity(context));
                boolean location = new NearbyLocationConsent(context).isGranted();
                boolean permission = hasLocationPermission();
                boolean manual = manualConsent == api.hasMenuComparisonConsent();
                boolean automatic = api.hasMealGuidanceConsent()
                        && readOnlyIdentity(context).mealGuidanceConsentVersion == before.mealGuidanceConsentVersion;
                boolean records = recordsBefore.equals(recordFingerprint(api));
                report.addProperty("sameAccountAndSession", account);
                report.addProperty("locationConsentPreserved", location);
                report.addProperty("foregroundLocationPermissionPreserved", permission);
                report.addProperty("manualComparisonConsentPreserved", manual);
                report.addProperty("automaticGuidanceConsentPreserved", automatic);
                report.addProperty("recentSevenDayHealthRecordsUnchanged", records);
                preservationCompleted = true;
                preservationOk = account && location && permission && manual && automatic && records && !unrelatedActivity.get();
            } catch (Exception | AssertionError unavailable) {
                // Export neither the secure envelope nor error contents which could contain identifiers.
                report.addProperty("preservationChecksCompleted", false);
            }
            report.addProperty("preservationChecksCompleted", preservationCompleted);
            report.addProperty("unrelatedMainOrLiveOpened", unrelatedActivity.get());
            report.addProperty("menuPersonalizationVerified", anyPersonalizedCardVerified);
            report.addProperty("brandStandardPersonalizationVerified", anyBrandStandardPersonalizedCardVerified);
            addCoverageSummary();
            addEvidenceAndScreenshotSummary();
            report.addProperty("passed", passed && preservationCompleted && preservationOk);
            report.addProperty("lastCheckpoint", checkpoint);
            if (last != null) report.add("lastResult", last.safeReport());
            try {
                writePrivateJson(newlyAddedBrands.isEmpty() ? REPORT : EXPANDED_REPORT, report);
            } finally {
                ActivityLifecycleMonitorRegistry.getInstance().removeLifecycleCallback(observer);
                if (host != null) host.close();
            }
            if (passed && (!preservationCompleted || !preservationOk))
                throw new AssertionError("Final preservation checks could not confirm unchanged account and records");
        }
    }

    private void parseReviewedBrands(Bundle arguments) {
        String brands = arguments.getString("expectedBrandIds", "").trim();
        String aliases = arguments.getString("reviewedBrandAliases", "").trim();
        String[] brandValues = brands.split(",", -1), aliasGroups = aliases.split(";", -1);
        assertTrue("Explicit reviewed brand and alias groups are required", !brands.isEmpty() && !aliases.isEmpty()
                && brandValues.length == aliasGroups.length && brandValues.length <= 20);
        for (int index = 0; index < brandValues.length; index++) {
            String brand = brandValues[index].trim();
            assertTrue("Expected brand identifiers must be bounded catalogue identifiers", brand.matches("[A-Za-z0-9_.-]{1,80}"));
            Set<String> reviewedAliases = new LinkedHashSet<>();
            for (String alias : aliasGroups[index].split("\\|", -1)) {
                assertTrue("Reviewed aliases must be explicit bounded brand names", !alias.trim().isEmpty()
                        && alias.length() <= 80 && !alias.matches("(?s).*\\p{Cntrl}.*"));
                String canonical = compactBrandLabel(alias);
                assertFalse("A reviewed alias must contain a real brand name", canonical.isEmpty());
                reviewedAliases.add(canonical);
            }
            assertNull("A reviewed brand must occur only once", reviewedBrands.put(brand, reviewedAliases));
        }
        String added = arguments.getString("newlyAddedBrandIds", "").trim();
        if (!added.isEmpty()) for (String value : added.split(",", -1)) {
            String brand = value.trim();
            assertTrue("Newly added brands must be unique members of the reviewed allowlist",
                    reviewedBrands.containsKey(brand) && newlyAddedBrands.add(brand));
            newBrandDiscoveries.put(brand, 0);
            newBrandMenuCardChecks.put(brand, 0);
            newBrandPersonalizedCardChecks.put(brand, 0);
        }
    }

    private void addCoverageSummary() {
        report.addProperty("newlyAddedBrandPersonalizationVerified", anyNewBrandPersonalizedCardVerified);
        report.addProperty("nutritionSelectionsObserved", nutritionSelectionsObserved);
        report.addProperty("menuNameSelectionsObserved", menuNameSelectionsObserved);
        report.addProperty("nutritionSelectionUiChecks", nutritionSelectionUiChecks);
        report.addProperty("menuNameSelectionUiChecks", menuNameSelectionUiChecks);
        report.addProperty("publishedNutritionMenuUiChecks", publishedNutritionMenuUiChecks);
        report.addProperty("unpublishedNutritionMenuUiChecks", unpublishedNutritionMenuUiChecks);
        report.addProperty("coverageCountsAreSearchAndCardObservationsNotUniqueRestaurants", true);
        report.addProperty("newlyAddedDiscoveryUsesReturnedReviewedMenuBrandMetadata", true);
        JsonObject discoveries = new JsonObject(), cards = new JsonObject(), personalized = new JsonObject();
        newBrandDiscoveries.forEach(discoveries::addProperty);
        newBrandMenuCardChecks.forEach(cards::addProperty);
        newBrandPersonalizedCardChecks.forEach(personalized::addProperty);
        report.add("newlyAddedBrandDiscoveryCounts", discoveries);
        report.add("newlyAddedBrandMenuCardVerifiedCounts", cards);
        report.add("newlyAddedBrandPersonalizedCardVerifiedCounts", personalized);
    }

    private void addEvidenceAndScreenshotSummary() {
        report.addProperty("recordedFoodAndExerciseRequired", requireRecordedFoodAndExercise);
        report.addProperty("goalEvidenceSelectedByMenuComparison", goalSelectedByMenu);
        report.addProperty("goalEvidenceSelectedByMealGuidance", goalSelectedByMeal);
        report.addProperty("foodEvidenceSelectedByMenuComparison", foodSelectedByMenu);
        report.addProperty("foodEvidenceSelectedByMealGuidance", foodSelectedByMeal);
        report.addProperty("exerciseEvidenceSelectedByMenuComparison", exerciseSelectedByMenu);
        report.addProperty("exerciseEvidenceSelectedByMealGuidance", exerciseSelectedByMeal);
        report.addProperty("screenshotsApproved", screenshotsApproved);
        report.addProperty("actualScreenScreenshotCount", screenshotCount);
        report.addProperty("overviewScreenshotCaptured", overviewScreenshotCaptured);
        report.addProperty("newBrandCardScreenshotCaptured", cardScreenshotCaptured);
        report.addProperty("newBrandCardScreenshotIsPersonalized", newBrandCardScreenshotIsPersonalized);
        report.addProperty("selectedPersonalizedMenuScreenshotCaptured", menuScreenshotCaptured);
        report.addProperty("screenshotCaptureStatus", !screenshotsApproved ? "NOT_REQUESTED"
                : overviewScreenshotCaptured && cardScreenshotCaptured && menuScreenshotCaptured && screenshotCount == 3
                ? "COMPLETE" : "INCOMPLETE");
    }

    private void recordSelectedEvidence(JsonObject evidence) {
        LiveDiningPersonalizationEvidence.assertSafe(evidence);
        JsonObject goal = evidence.getAsJsonObject("goalEvidence");
        JsonObject food = evidence.getAsJsonObject("foodEvidence");
        JsonObject exercise = evidence.getAsJsonObject("exerciseEvidence");
        if (requireRecordedFoodAndExercise) {
            assertRecordedEvidence(food, "Recorded food must be present and match the actual personalization context");
            assertRecordedEvidence(exercise, "Recorded exercise must be present and match the actual personalization context");
        }
        // A matched snapshot alone is not a claim that AI actually used this evidence.
        // These values come only from exact rendered, server-validated reason mappings.
        goalSelectedByMenu |= goal.get("selectedByMenuComparison").getAsBoolean();
        goalSelectedByMeal |= goal.get("selectedByMealGuidance").getAsBoolean();
        foodSelectedByMenu |= food.get("selectedByMenuComparison").getAsBoolean();
        foodSelectedByMeal |= food.get("selectedByMealGuidance").getAsBoolean();
        exerciseSelectedByMenu |= exercise.get("selectedByMenuComparison").getAsBoolean();
        exerciseSelectedByMeal |= exercise.get("selectedByMealGuidance").getAsBoolean();
    }

    private static void assertRecordedEvidence(JsonObject evidence, String safeFailure) {
        String availability = evidence.get("availability").getAsString();
        assertTrue(safeFailure, List.of("TODAY_AND_RECENT_RECORDS", "RECENT_RECORDS_ONLY").contains(availability)
                && "MATCHED".equals(evidence.get("calculation").getAsString()));
    }

    private static String compactBrandLabel(String value) {
        return Normalizer.normalize(value, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT)
                .replaceAll("[\\s\\p{Punct}·]", "");
    }

    private boolean matchesReviewedAlias(String placeName, String brandId) {
        Set<String> aliases = reviewedBrands.get(brandId);
        if (aliases == null) return false;
        String name = compactBrandLabel(placeName);
        for (String alias : aliases) if (name.startsWith(alias)) return true;
        return false;
    }

    private boolean hasLocationPermission() {
        return context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
                || context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    private Observation awaitResult(int afterRevision) {
        long until = SystemClock.uptimeMillis() + WAIT_MS;
        do {
            AtomicReference<Observation> current = new AtomicReference<>();
            host.onActivity(activity -> current.set(new Observation(state(activity))));
            last = current.get();
            if (last.revision > afterRevision && "RESULTS".equals(last.stage)) return last;
            if (List.of("ERROR", "UNAUTHORIZED", "DENIED", "LOCATION_OFF", "TIMEOUT", "STOPPED").contains(last.stage))
                throw new AssertionError("The actual current-GPS search stopped before results");
            SystemClock.sleep(250);
        } while (SystemClock.uptimeMillis() < until);
        throw new AssertionError("The actual current-GPS search exceeded its bounded wait");
    }

    private void observeAndCheck(Observation value, String action) throws Exception {
        checkpoint = action + "_OBSERVATION";
        if (personalizationEvidence != null) {
            host.onActivity(activity -> value.personalizationEvidence = personalizationEvidence.observe(state(activity).result));
            report.add("lastResult", value.safeReport());
            assertTrue("Saved goal and food/exercise aggregates must match existing read-only records",
                    value.personalizationEvidence.get("savedGoalAndAggregatesMatch").getAsBoolean());
            recordSelectedEvidence(value.personalizationEvidence);
        }
        report.add("lastResult", value.safeReport());
        if (Double.isFinite(expectedPublicLatitude)) assertTrue("The real search must use the approved public test location",
                value.expectedPublicTestLocationMatched);
        assertTrue("The actual provider must return at least one restaurant", value.restaurantCount > 0);
        assertTrue("Actual meal guidance did not become READY", "READY".equals(value.guidanceStatus)
                && value.directionCount > 0 && value.directionCount <= 2);
        assertTrue("Connected menus must carry a reviewed brand and recognized menu scope", value.allMenuBrandsAndScopesReviewed);
        assertTrue("Connected menu facts must remain valid public facts, not copied prose or previews", value.publicFactsValid);
        assertTrue("Every actual selected reference must resolve to an allowlisted menu and carry its own reason", value.selectedRefsValid);
        nutritionSelectionsObserved += value.nutritionSelectionCount;
        menuNameSelectionsObserved += value.menuNameSelectionCount;
        value.newlyAddedConnectedPlacesByBrand.forEach((brand, count) -> newBrandDiscoveries.merge(brand, count, Integer::sum));
        Set<String> targets = new LinkedHashSet<>();
        if (value.selectedMenuCount > 0) {
            assertTrue("The server must retain personalized menu order", "COMPARED".equals(value.menuStatus) && value.personalizedOrder);
            String target = value.selectedReviewedPlace;
            assertNotNull("An actual selected allowlisted card is required", target);
            targets.add(target);
        }
        // Discoverability and honest facts must also work on new-brand general-discovery cards.
        // Target identities stay only in memory; the report stores reviewed brand IDs and booleans.
        targets.addAll(value.newlyAddedPlaceBrands.keySet());
        for (String target : targets) {
            selectCard(target);
            AtomicReference<Snapshot> displayed = new AtomicReference<>();
            host.onActivity(activity -> {
                Snapshot card = new Snapshot(state(activity), target);
                card.observeCard(activity, state(activity));
                displayed.set(card);
                if (target.equals(value.selectedReviewedPlace)) value.card = card;
            });
            Snapshot card = displayed.get();
            Set<String> newBrands = value.newlyAddedPlaceBrands.get(target);
            JsonObject cardReport = null;
            if (newBrands != null) {
                cardReport = new JsonObject();
                JsonArray brands = new JsonArray(); newBrands.forEach(brands::add);
                cardReport.add("newlyAddedBrandIds", brands);
                cardReport.addProperty("personalizedCard", card.boundCardPersonalized);
                cardReport.addProperty("presentationVerified", false);
                cardReport.add("presentation", card.safeReport());
                value.newlyAddedCardPresentations.add(cardReport);
            }
            assertTrue("The actual card must retain valid factual menus", card.boundCardSelected
                    && card.boundMenusArePublicFacts && card.sourceProseAbsent);
            assertTrue("The actual card must display factual names, portions and nullable nutrition",
                    card.publicFactsLabelVisible && card.menuNamesVisible && card.portionVisible && card.knownNutritionVisible
                            && card.menuSourcesVisible && card.namesOnlyNoteCorrect && card.redundantPanelsAbsent);
            if (card.brandStandardMenuPresent) assertTrue("Brand standards must not be presented as confirmed branch sales",
                    card.brandStandardLabelVisible && card.branchVariationNoticeVisible);
            boolean personalized = card.boundCardPersonalized && card.boundSelectionCount > 0;
            if (target.equals(value.selectedReviewedPlace)) assertTrue("The selected card must retain automatic ranking", personalized);
            if (personalized) assertTrue("Personalized selections must display priority and their actual reasons",
                    card.automaticPriorityVisible && card.automaticReasonVisible && card.automaticDetailsVisible);
            verifyDisplayedMenuDetails(value);
            if (newBrands != null) {
                for (String brand : newBrands) {
                    value.newlyAddedMenuCardChecks.merge(brand, 1, Integer::sum);
                    newBrandMenuCardChecks.merge(brand, 1, Integer::sum);
                    if (personalized) {
                        value.newlyAddedPersonalizedCardChecks.merge(brand, 1, Integer::sum);
                        newBrandPersonalizedCardChecks.merge(brand, 1, Integer::sum);
                    }
                }
                cardReport.addProperty("presentationVerified", true);
                if (personalized) anyNewBrandPersonalizedCardVerified = true;
                if (screenshotsApproved && !cardScreenshotCaptured) {
                    scrollSectionToTop("restaurant-swipe-card");
                    captureActualScreen("live-candidate-fix-card.png");
                    cardScreenshotCaptured = true;
                    newBrandCardScreenshotIsPersonalized = personalized;
                }
            }
            if (personalized) {
                anyPersonalizedCardVerified = true;
                anyBrandStandardPersonalizedCardVerified |= card.brandStandardMenuPresent;
                if (screenshotsApproved && !menuScreenshotCaptured) capturePersonalizedMenuScreenshot();
            }
        }
        searches.add(value.safeReportWithAction(action));
        last = value;
    }

    /** Inspect actual native details locally; never follow source links or make another request. */
    private void verifyDisplayedMenuDetails(Observation observation) {
        List<DetailCheck> details = new ArrayList<>();
        host.onActivity(activity -> inspectDisplayedMenuFacts(activity, observation, details));
        for (DetailCheck detail : details) verifyActualMenuDetailEvidence(detail.item, detail.selection);
    }

    private void inspectDisplayedMenuFacts(NearbyRestaurantsActivity activity, Observation observation, List<DetailCheck> details) {
        NearbyRestaurantsActivity.NearbyState state = state(activity);
        View card = find(activity.getWindow().getDecorView(), view -> "restaurant-swipe-card".equals(view.getTag()));
        assertNotNull("The displayed menu card must exist", card);
        assertNotNull("A real result must be selected", state.selected);
        assertTrue("Every displayed source URL/name binding must remain in the single card footer",
                consolidatedMenuSourcesMatch(card, state.selected.menus));
        Set<String> displayedSummaries = new LinkedHashSet<>();
        for (NearbyRestaurantsActivity.Menu menu : state.selected.menus) {
            View title = find(card, view -> view instanceof TextView && menu.name.contentEquals(((TextView) view).getText()));
            View item = title != null && title.getParent() instanceof View ? (View) title.getParent() : null;
            assertNotNull("The actual menu item must be displayed", item);
            assertNull("Menu-source actions must not repeat inside each menu", find(item, view -> "restaurant-menu-source-menu".equals(view.getTag())
                    || "restaurant-menu-source-nutrition".equals(view.getTag())));
            if (menu.hasPublishedNutrition()) {
                publishedNutritionMenuUiChecks++; observation.publishedNutritionMenuUiChecks++;
            } else {
                assertTrue("Unpublished nutrition must not be rendered as zero", exactText(item, "영양 정보 미공개 · 메뉴명 참고")
                        && !exactText(item, "열량 0 kcal"));
                unpublishedNutritionMenuUiChecks++; observation.unpublishedNutritionMenuUiChecks++;
            }
            NearbyRestaurantsActivity.MenuComparisonRanking selection = state.result.menuPersonalization.forRef(menu.comparisonRef);
            if (selection == null) continue;
            assertTrue("The comparison basis must be explicit", "NUTRITION".equals(selection.comparisonBasis)
                    || "MENU_NAME".equals(selection.comparisonBasis));
            if (selection.explanation != null) {
                if (displayedSummaries.add(selection.explanation.summary)) assertTrue("The concise reason must be the actual validated response summary",
                        exactText(item, selection.explanation.summary));
                else assertFalse("A repeated conclusion must not be rendered again", exactText(item, selection.explanation.summary));
            } else assertTrue("Legacy responses must keep their actual first reason", !selection.reasons.isEmpty()
                    && exactText(item, selection.reasons.get(0)));
            details.add(new DetailCheck(item, selection));
            if ("NUTRITION".equals(selection.comparisonBasis)) {
                assertTrue("A nutritional comparison requires published nutrients and a known portion",
                        menu.hasPublishedNutrition() && "KNOWN".equals(menu.portionStatus) && !menu.portion.isEmpty());
                nutritionSelectionUiChecks++; observation.nutritionSelectionUiChecks++;
            } else {
                assertTrue("A menu-name comparison must retain its non-nutritional limitation",
                        selection.detailText().contains("메뉴명만 참고한 안내예요. 영양값과 분량을 비교한 결과는 아니에요."));
                menuNameSelectionUiChecks++; observation.menuNameSelectionUiChecks++;
            }
        }
    }

    private void verifyActualMenuDetailEvidence(View item, NearbyRestaurantsActivity.MenuComparisonRanking selection) {
        host.onActivity(activity -> {
            View details = find(item, view -> "menu-personalization-details".equals(view.getTag()));
            assertNotNull("Each selected menu must retain its own native details action", details);
            assertTrue("Open details through the actual bound click handler", details.performClick());
        });
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        try {
            // Public Espresso dialog matching retains the application's existing minimum API.
            onView(withId(android.R.id.button1)).inRoot(isDialog()).check((button, missing) -> {
                assertTrue("The actual native details close action must exist", missing == null && button != null);
                assertNativeEvidencePreserved(button.getRootView(), selection);
            });
        } finally {
            onView(withId(android.R.id.button1)).inRoot(isDialog()).perform(scrollTo(), click());
        }
    }

    private static void assertNativeEvidencePreserved(View root, NearbyRestaurantsActivity.MenuComparisonRanking selection) {
        assertNotNull("The actual menu-detail window must open", find(root, view -> "menu-detail-sheet".equals(view.getTag())));
        View evidence = find(root, view -> "menu-detail-evidence-body".equals(view.getTag()));
        assertTrue("Every original reason and limitation must remain accessible, initially folded", evidence instanceof TextView
                && evidence.getVisibility() == View.GONE && selection.detailText().contentEquals(((TextView) evidence).getText()));
        View toggle = find(root, view -> "menu-detail-evidence-toggle".equals(view.getTag()));
        assertNotNull("Full evidence must be explicitly expandable", toggle);
        assertTrue("Expand evidence through the actual bound handler", toggle.performClick());
        assertEquals("The original evidence must be visible after expansion", View.VISIBLE, evidence.getVisibility());
        String shown = ((TextView) evidence).getText().toString();
        for (String reason : selection.reasons) assertTrue("No response reason may disappear from native details", shown.contains(reason));
        for (String limitation : selection.limitations) assertTrue("No response limitation may disappear from native details", shown.contains(limitation));
        if (selection.explanation != null) {
            assertTrue("The actual selected conclusion must remain in details", shown.contains(selection.explanation.summary));
            for (String detail : selection.explanation.details) assertTrue("No calculation detail may disappear", shown.contains(detail));
            for (String tradeoff : selection.explanation.tradeoffs) assertTrue("No tradeoff may disappear", shown.contains(tradeoff));
        }
    }

    private static final class DetailCheck {
        final View item;
        final NearbyRestaurantsActivity.MenuComparisonRanking selection;
        DetailCheck(View item, NearbyRestaurantsActivity.MenuComparisonRanking selection) {
            this.item = item; this.selection = selection;
        }
    }

    private static boolean exactText(View root, String text) {
        return find(root, view -> view instanceof TextView && text.contentEquals(((TextView) view).getText())) != null;
    }

    private void selectCard(String exactPlaceId) {
        final int[] target = {-1};
        host.onActivity(activity -> {
            List<NearbyRestaurantsActivity.Place> places = state(activity).result.places;
            for (int index = 0; index < places.size(); index++) if (exactPlaceId.equals(places.get(index).placeId)) target[0] = index;
        });
        assertTrue("The selected reviewed card must exist in the actual response", target[0] >= 0);
        while (selectedIndex() != target[0]) {
            int previous = selectedIndex();
            host.onActivity(activity -> {
                View deck = find(activity.getWindow().getDecorView(), view -> "restaurant-swipe-deck".equals(view.getTag()));
                assertNotNull("The real card deck is required", deck);
                assertTrue("The selected card must be reachable through normal UI navigation", deck.performAccessibilityAction(
                        previous < target[0] ? AccessibilityNodeInfo.ACTION_SCROLL_FORWARD : AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD, null));
            });
            await(() -> selectedIndex() != previous, 5_000, "Card navigation did not settle");
        }
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        host.onActivity(activity -> {
            View root = activity.getWindow().getDecorView();
            View deck = find(root, view -> "restaurant-swipe-deck".equals(view.getTag()));
            ScrollView scroll = (ScrollView) find(root, view -> view instanceof ScrollView);
            assertNotNull("The selected card viewport is required", scroll);
            assertNotNull("The selected card deck is required", deck);
            int[] cardPosition = new int[2], viewportPosition = new int[2];
            deck.getLocationOnScreen(cardPosition);
            scroll.getLocationOnScreen(viewportPosition);
            scroll.scrollBy(0, cardPosition[1] - viewportPosition[1]);
        });
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
    }

    private int selectedIndex() {
        final int[] index = {-1};
        host.onActivity(activity -> index[0] = state(activity).selectedIndex());
        return index[0];
    }

    private void scrollScreenToTop() {
        host.onActivity(activity -> {
            View root = activity.getWindow().getDecorView();
            ScrollView scroll = (ScrollView) find(root, view -> view instanceof ScrollView);
            assertNotNull("The actual search viewport must exist", scroll);
            scroll.scrollTo(0, 0);
        });
        settleScreenForCapture();
    }

    private void capturePersonalizedMenuScreenshot() throws Exception {
        host.onActivity(activity -> {
            View root = activity.getWindow().getDecorView();
            View card = find(root, view -> "restaurant-swipe-card".equals(view.getTag()));
            NearbyRestaurantsActivity.NearbyState value = state(activity);
            assertNotNull("The actual personalized card must exist for a menu screenshot", card);
            assertNotNull("The selected restaurant must exist for a menu screenshot", value.selected);
            View menuItem = null;
            for (NearbyRestaurantsActivity.Menu menu : value.selected.menus) {
                if (value.result.menuPersonalization.forRef(menu.comparisonRef) == null) continue;
                View title = find(card, view -> view instanceof TextView && menu.name.contentEquals(((TextView) view).getText()));
                if (title != null && title.getParent() instanceof View) { menuItem = (View) title.getParent(); break; }
            }
            assertNotNull("An actual selected menu item must exist for its screenshot", menuItem);
            scrollViewToTop(root, menuItem);
        });
        settleScreenForCapture();
        captureActualScreen("live-candidate-fix-menu.png");
        menuScreenshotCaptured = true;
    }

    private void scrollSectionToTop(String tag) {
        host.onActivity(activity -> {
            View root = activity.getWindow().getDecorView();
            View target = find(root, view -> tag.equals(view.getTag()));
            assertNotNull("The actual approved screenshot section must exist", target);
            scrollViewToTop(root, target);
        });
        settleScreenForCapture();
    }

    private static void scrollViewToTop(View root, View target) {
        ScrollView scroll = (ScrollView) find(root, view -> view instanceof ScrollView);
        assertNotNull("The actual approved screenshot viewport must exist", scroll);
        int[] targetPosition = new int[2], viewportPosition = new int[2];
        target.getLocationOnScreen(targetPosition);
        scroll.getLocationOnScreen(viewportPosition);
        scroll.scrollBy(0, targetPosition[1] - viewportPosition[1]);
    }

    private static void settleScreenForCapture() {
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        // Give surface-backed Maps and normal scroll rendering a bounded compositor turn.
        SystemClock.sleep(450);
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
    }

    /** Full actual-screen capture includes the surface-backed map; never opens another app. */
    private void captureActualScreen(String filename) throws Exception {
        assertTrue("Actual-screen capture requires separate explicit approval", screenshotsApproved);
        assertTrue("Only the three bounded evidence filenames may be written", Set.of(
                "live-candidate-fix-overview.png", "live-candidate-fix-card.png", "live-candidate-fix-menu.png").contains(filename));
        Bitmap image = null;
        try {
            settleScreenForCapture();
            host.onActivity(activity -> {
                assertTrue("Only the resumed actual search screen may be captured", activity.hasWindowFocus()
                        && !activity.isFinishing() && !activity.isDestroyed());
                assertEquals("Only settled actual search results may be captured", NearbyRestaurantsActivity.Stage.RESULTS,
                        state(activity).stage);
            });
            image = InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot();
            assertNotNull("An approved actual-screen screenshot must be available", image);
            assertTrue("The actual-screen image must be bounded", image.getWidth() > 0 && image.getHeight() > 0
                    && image.getWidth() <= 4096 && image.getHeight() <= 8192
                    && (long) image.getWidth() * image.getHeight() <= 16_777_216L);
            try (FileOutputStream output = new FileOutputStream(new File(context.getFilesDir(), filename))) {
                assertTrue("The approved actual-screen image must save privately", image.compress(Bitmap.CompressFormat.PNG, 100, output));
            }
            screenshotCount++;
        } catch (Exception | OutOfMemoryError unavailable) {
            throw new AssertionError("An approved actual-screen capture could not be saved privately");
        } finally {
            if (image != null) image.recycle();
        }
    }

    private void writePrivateJson(String filename, JsonObject data) throws Exception {
        try (FileOutputStream output = new FileOutputStream(new File(context.getFilesDir(), filename))) {
            output.write(new GsonBuilder().setPrettyPrinting().create().toJson(data).getBytes(StandardCharsets.UTF_8));
        }
    }

    private final class Observation {
        final String stage, guidanceStatus, menuStatus;
        final int revision, radiusMeters, restaurantCount, directionCount, connectedMenuCount, selectedMenuCount,
                brandStandardMenuCount, branchReviewedMenuCount, nutritionSelectionCount, menuNameSelectionCount,
                inputMenuCount, comparedMenuCount;
        final boolean allMenuBrandsAndScopesReviewed, publicFactsValid, selectedRefsValid, personalizedOrder;
        final boolean expectedPublicTestLocationChecked, expectedPublicTestLocationMatched;
        final Map<String, Integer> connectedPlacesByBrand = new LinkedHashMap<>();
        final Map<String, Integer> connectedMenusByBrand = new LinkedHashMap<>();
        final Map<String, Integer> selectedMenusByBrand = new LinkedHashMap<>();
        final Map<String, Integer> unconnectedCompactAliasHintsByBrand = new LinkedHashMap<>();
        int ambiguousHintCount;
        final Map<String, Set<String>> newlyAddedPlaceBrands = new LinkedHashMap<>();
        final Map<String, Integer> newlyAddedConnectedPlacesByBrand = new LinkedHashMap<>();
        final Map<String, Integer> newlyAddedMenuCardChecks = new LinkedHashMap<>();
        final Map<String, Integer> newlyAddedPersonalizedCardChecks = new LinkedHashMap<>();
        final JsonArray newlyAddedCardPresentations = new JsonArray();
        int nutritionSelectionUiChecks, menuNameSelectionUiChecks;
        int publishedNutritionMenuUiChecks, unpublishedNutritionMenuUiChecks;
        final String selectedReviewedPlace;
        Snapshot card;
        JsonObject personalizationEvidence;

        Observation(NearbyRestaurantsActivity.NearbyState value) {
            expectedPublicTestLocationChecked = Double.isFinite(expectedPublicLatitude);
            expectedPublicTestLocationMatched = expectedPublicTestLocationChecked
                    && Math.abs(value.latitude - expectedPublicLatitude) < 0.0005
                    && Math.abs(value.longitude - expectedPublicLongitude) < 0.0005;
            stage = safeStatus(value.stage.name());
            revision = value.revision;
            radiusMeters = value.requestRadiusMeters;
            guidanceStatus = safeStatus(value.result.mealGuidance.status);
            menuStatus = safeStatus(value.result.menuPersonalization.status);
            restaurantCount = value.result.places.size();
            directionCount = value.result.mealGuidance.directions.size();
            selectedMenuCount = value.result.menuPersonalization.rankings.size();
            inputMenuCount = value.result.menuPersonalization.inputMenuCount;
            comparedMenuCount = value.result.menuPersonalization.comparedMenuCount;
            personalizedOrder = "PERSONALIZED_MENU_CHOICES".equals(value.result.ranking);
            int connected = 0, standardCount = 0, branchCount = 0, nutritionSelections = 0, nameSelections = 0;
            boolean allowlisted = true, factsValid = true, refsValid = true;
            String selectedPlace = null;
            Map<String, String> eligibleReferences = new LinkedHashMap<>();
            Map<String, String> referencePlaces = new LinkedHashMap<>();
            for (NearbyRestaurantsActivity.Place place : value.result.places) {
                if (place.menus.isEmpty()) {
                    // Diagnostic hint only: compact prefixes do not enforce the server's word
                    // boundary/exclusion policy and must never establish a verified brand.
                    String hint = null; int hintCount = 0;
                    for (String brand : reviewedBrands.keySet()) if (matchesReviewedAlias(place.name, brand)) {
                        hint = brand; hintCount++;
                    }
                    if (hintCount == 1) unconnectedCompactAliasHintsByBrand.merge(hint, 1, Integer::sum);
                    else if (hintCount > 1) ambiguousHintCount++;
                    continue;
                }
                Set<String> placeBrands = new LinkedHashSet<>();
                for (NearbyRestaurantsActivity.Menu menu : place.menus) {
                    connected++;
                    String brand = reviewedBrands.containsKey(menu.brandId) ? menu.brandId : null;
                    boolean reviewed = brand != null && menu.knownMenuScope() && matchesReviewedAlias(place.name, brand);
                    allowlisted &= reviewed;
                    if (menu.brandStandard()) standardCount++;
                    else if ("BRANCH_REVIEWED".equals(menu.menuScope)) branchCount++;
                    if (reviewed) {
                        placeBrands.add(brand);
                        connectedMenusByBrand.merge(brand, 1, Integer::sum);
                    }
                    factsValid &= menu.publicFactsOnly() && !menu.developmentPreview
                            && menu.eligibleComparisonRef() && menu.reasons.isEmpty();
                    if (reviewed && menu.eligibleComparisonRef()) {
                        eligibleReferences.put(menu.comparisonRef, brand);
                        // A standard menu can appear in several branches, but only the closest
                        // selected branch is promoted. Inspect that actual personalized card,
                        // not a later general-discovery branch which shares the same menu ref.
                        if ("RECORD_MENU_GUIDANCE".equals(place.recommendationBasis))
                            referencePlaces.putIfAbsent(menu.comparisonRef, place.placeId);
                    }
                }
                for (String brand : placeBrands) {
                    connectedPlacesByBrand.merge(brand, 1, Integer::sum);
                    if (newlyAddedBrands.contains(brand)) {
                        newlyAddedPlaceBrands.computeIfAbsent(place.placeId, unused -> new LinkedHashSet<>()).add(brand);
                        newlyAddedConnectedPlacesByBrand.merge(brand, 1, Integer::sum);
                    }
                }
            }
            for (NearbyRestaurantsActivity.MenuComparisonRanking ranking : value.result.menuPersonalization.rankings) {
                String brand = eligibleReferences.get(ranking.comparisonRef);
                boolean nutrition = "NUTRITION".equals(ranking.comparisonBasis), name = "MENU_NAME".equals(ranking.comparisonBasis);
                refsValid &= brand != null && !ranking.reasons.isEmpty() && (nutrition || name);
                if (brand != null) {
                    selectedMenusByBrand.merge(brand, 1, Integer::sum);
                    if (selectedPlace == null) selectedPlace = referencePlaces.get(ranking.comparisonRef);
                    if (nutrition) nutritionSelections++;
                    if (name) nameSelections++;
                }
            }
            connectedMenuCount = connected;
            brandStandardMenuCount = standardCount;
            branchReviewedMenuCount = branchCount;
            nutritionSelectionCount = nutritionSelections;
            menuNameSelectionCount = nameSelections;
            allMenuBrandsAndScopesReviewed = allowlisted;
            publicFactsValid = factsValid;
            selectedRefsValid = refsValid;
            selectedReviewedPlace = selectedPlace;
        }

        JsonObject safeReportWithAction(String action) {
            JsonObject data = safeReport();
            data.addProperty("action", action);
            return data;
        }

        JsonObject safeReport() {
            JsonObject data = new JsonObject();
            data.addProperty("stage", stage);
            data.addProperty("expectedPublicTestLocationChecked", expectedPublicTestLocationChecked);
            data.addProperty("expectedPublicTestLocationMatched", expectedPublicTestLocationMatched);
            data.addProperty("guidanceStatus", guidanceStatus);
            data.addProperty("menuPersonalizationStatus", menuStatus);
            data.addProperty("radiusMeters", radiusMeters);
            data.addProperty("restaurantCount", restaurantCount);
            data.addProperty("guidanceDirectionCount", directionCount);
            data.addProperty("connectedMenuCount", connectedMenuCount);
            data.addProperty("selectedMenuCount", selectedMenuCount);
            data.addProperty("inputMenuCount", inputMenuCount);
            data.addProperty("comparedMenuCount", comparedMenuCount);
            data.addProperty("nutritionSelectionsObserved", nutritionSelectionCount);
            data.addProperty("menuNameSelectionsObserved", menuNameSelectionCount);
            data.addProperty("nutritionSelectionUiChecks", nutritionSelectionUiChecks);
            data.addProperty("menuNameSelectionUiChecks", menuNameSelectionUiChecks);
            data.addProperty("publishedNutritionMenuUiChecks", publishedNutritionMenuUiChecks);
            data.addProperty("unpublishedNutritionMenuUiChecks", unpublishedNutritionMenuUiChecks);
            data.addProperty("brandStandardMenuCount", brandStandardMenuCount);
            data.addProperty("branchReviewedMenuCount", branchReviewedMenuCount);
            data.addProperty("connectedRestaurantCount", connectedPlacesByBrand.values().stream().mapToInt(Integer::intValue).sum());
            data.addProperty("connectedReviewedBrandCount", connectedPlacesByBrand.size());
            data.addProperty("allMenuBrandsAndScopesReviewed", allMenuBrandsAndScopesReviewed);
            data.addProperty("publicFactsValid", publicFactsValid);
            data.addProperty("selectedRefsValid", selectedRefsValid);
            data.addProperty("personalizedOrder", personalizedOrder);
            JsonObject places = new JsonObject(), menus = new JsonObject(), selections = new JsonObject();
            connectedPlacesByBrand.forEach(places::addProperty);
            connectedMenusByBrand.forEach(menus::addProperty);
            selectedMenusByBrand.forEach(selections::addProperty);
            data.add("connectedPlaceCountsByBrand", places);
            data.add("connectedMenuCountsByBrand", menus);
            data.add("selectedMenuCountsByBrand", selections);
            JsonObject hints = new JsonObject();
            unconnectedCompactAliasHintsByBrand.forEach(hints::addProperty);
            data.add("unconnectedCompactAliasHintsByBrand", hints);
            data.addProperty("ambiguousHintCount", ambiguousHintCount);
            data.addProperty("unconnectedCompactAliasHintsAreNotVerifiedBrandAssignments", true);
            JsonObject discoveries = new JsonObject(), cards = new JsonObject(), personalized = new JsonObject();
            newlyAddedConnectedPlacesByBrand.forEach(discoveries::addProperty);
            newlyAddedMenuCardChecks.forEach(cards::addProperty);
            newlyAddedPersonalizedCardChecks.forEach(personalized::addProperty);
            data.add("newlyAddedBrandDiscoveryCounts", discoveries);
            data.add("newlyAddedBrandMenuCardVerifiedCounts", cards);
            data.add("newlyAddedBrandPersonalizedCardVerifiedCounts", personalized);
            data.add("newlyAddedCardPresentations", newlyAddedCardPresentations);
            if (personalizationEvidence != null) data.add("recordEvidenceVerification", personalizationEvidence);
            if (card != null) data.add("selectedCardPresentation", card.safeReport());
            return data;
        }
    }
}
