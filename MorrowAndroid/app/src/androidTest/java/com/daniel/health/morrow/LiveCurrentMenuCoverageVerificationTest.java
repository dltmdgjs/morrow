package com.daniel.health.morrow;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.ScrollView;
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

/**
 * Human-approved, opt-in normal current-GPS journey using the existing authenticated debug app.
 * Pass verifyLiveCurrentMenuCoverage=true, comma-separated expectedBrandIds, and same-order
 * reviewedBrandAliases groups separated by semicolons (aliases within a group use |). These
 * explicitly reviewed aliases check the server's BRAND_STANDARD/brandId contract; no branch
 * identity or actual on-site menu availability is inferred or claimed.
 * Launches only Nearby, lets its normal GPS acquisition run, then changes the real radius bar to
 * 3 km once. Optional additionalRadiusMeters=100/300/500 checks a smaller real UI radius.
 * temporaryGpsScenario=true labels an externally human-approved temporary emulator fix; this
 * verifier itself never changes GPS, grants consent/permission, signs in/out or writes records.
 * The existing v2 and location agreements must already be valid. No synthetic transport is used.
 * Stores only a safe status/count/preservation report. Google search result names, addresses,
 * place identifiers, coordinates and response bodies are never written to diagnostic files.
 */
@RunWith(AndroidJUnit4.class)
public final class LiveCurrentMenuCoverageVerificationTest {
    public static final String REPORT = "live-current-menu-coverage-verification.json";
    private static final long WAIT_MS = 60_000;
    private final JsonObject report = new JsonObject();
    private final JsonArray searches = new JsonArray();
    private final Map<String, Set<String>> reviewedBrands = new LinkedHashMap<>();
    private Context context;
    private HealthGateway api;
    private ActivityScenario<NearbyRestaurantsActivity> host;
    private Observation last;
    private boolean anyPersonalizedCardVerified;
    private boolean anyBrandStandardPersonalizedCardVerified;
    private String checkpoint = "PRECONDITIONS";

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
            report.addProperty("passed", passed && preservationCompleted && preservationOk);
            report.addProperty("lastCheckpoint", checkpoint);
            if (last != null) report.add("lastResult", last.safeReport());
            try {
                writePrivateJson(REPORT, report);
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
        report.add("lastResult", value.safeReport());
        assertTrue("The actual provider must return at least one restaurant", value.restaurantCount > 0);
        assertTrue("Actual meal guidance did not become READY", "READY".equals(value.guidanceStatus)
                && value.directionCount > 0 && value.directionCount <= 2);
        assertTrue("Connected menus must carry a reviewed brand and recognized menu scope", value.allMenuBrandsAndScopesReviewed);
        assertTrue("Connected menu facts must remain valid public facts, not copied prose or previews", value.publicFactsValid);
        assertTrue("Every actual selected reference must resolve to an allowlisted menu and carry its own reason", value.selectedRefsValid);
        if (value.selectedMenuCount > 0) {
            assertTrue("The server must retain personalized menu order", "COMPARED".equals(value.menuStatus) && value.personalizedOrder);
            String target = value.selectedReviewedPlace;
            assertNotNull("An actual selected allowlisted card is required", target);
            selectCard(target);
            host.onActivity(activity -> {
                Snapshot card = new Snapshot(state(activity), target);
                card.observeCard(activity, state(activity));
                value.card = card;
            });
            Snapshot card = value.card;
            assertTrue("The selected card must retain automatic menu ranking and factual menus", card.boundCardSelected
                    && card.boundCardPersonalized && card.boundMenusArePublicFacts && card.sourceProseAbsent);
            assertTrue("The actual card must display factual names, portions and nullable nutrition separately from AI reasons",
                    card.publicFactsLabelVisible && card.menuNamesVisible && card.portionVisible && card.knownNutritionVisible
                            && card.menuSourcesVisible && card.namesOnlyNoteCorrect && card.automaticPriorityVisible
                            && card.automaticReasonVisible && card.automaticDetailsVisible);
            if (card.brandStandardMenuPresent) assertTrue("Brand standards must not be presented as confirmed branch sales",
                    card.brandStandardLabelVisible && card.branchVariationNoticeVisible);
            anyPersonalizedCardVerified = true;
            anyBrandStandardPersonalizedCardVerified |= card.brandStandardMenuPresent;
        }
        searches.add(value.safeReportWithAction(action));
        last = value;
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

    private void writePrivateJson(String filename, JsonObject data) throws Exception {
        try (FileOutputStream output = new FileOutputStream(new File(context.getFilesDir(), filename))) {
            output.write(new GsonBuilder().setPrettyPrinting().create().toJson(data).getBytes(StandardCharsets.UTF_8));
        }
    }

    private final class Observation {
        final String stage, guidanceStatus, menuStatus;
        final int revision, radiusMeters, restaurantCount, directionCount, connectedMenuCount, selectedMenuCount,
                brandStandardMenuCount, branchReviewedMenuCount;
        final boolean allMenuBrandsAndScopesReviewed, publicFactsValid, selectedRefsValid, personalizedOrder;
        final Map<String, Integer> connectedPlacesByBrand = new LinkedHashMap<>();
        final Map<String, Integer> connectedMenusByBrand = new LinkedHashMap<>();
        final Map<String, Integer> selectedMenusByBrand = new LinkedHashMap<>();
        final String selectedReviewedPlace;
        Snapshot card;

        Observation(NearbyRestaurantsActivity.NearbyState value) {
            stage = safeStatus(value.stage.name());
            revision = value.revision;
            radiusMeters = value.requestRadiusMeters;
            guidanceStatus = safeStatus(value.result.mealGuidance.status);
            menuStatus = safeStatus(value.result.menuPersonalization.status);
            restaurantCount = value.result.places.size();
            directionCount = value.result.mealGuidance.directions.size();
            selectedMenuCount = value.result.menuPersonalization.rankings.size();
            personalizedOrder = "PERSONALIZED_MENU_CHOICES".equals(value.result.ranking);
            int connected = 0, standardCount = 0, branchCount = 0;
            boolean allowlisted = true, factsValid = true, refsValid = true;
            String selectedPlace = null;
            Map<String, String> eligibleReferences = new LinkedHashMap<>();
            Map<String, String> referencePlaces = new LinkedHashMap<>();
            for (NearbyRestaurantsActivity.Place place : value.result.places) {
                if (place.menus.isEmpty()) continue;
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
                for (String brand : placeBrands) connectedPlacesByBrand.merge(brand, 1, Integer::sum);
            }
            for (NearbyRestaurantsActivity.MenuComparisonRanking ranking : value.result.menuPersonalization.rankings) {
                String brand = eligibleReferences.get(ranking.comparisonRef);
                refsValid &= brand != null && !ranking.reasons.isEmpty();
                if (brand != null) {
                    selectedMenusByBrand.merge(brand, 1, Integer::sum);
                    if (selectedPlace == null) selectedPlace = referencePlaces.get(ranking.comparisonRef);
                }
            }
            connectedMenuCount = connected;
            brandStandardMenuCount = standardCount;
            branchReviewedMenuCount = branchCount;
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
            data.addProperty("guidanceStatus", guidanceStatus);
            data.addProperty("menuPersonalizationStatus", menuStatus);
            data.addProperty("radiusMeters", radiusMeters);
            data.addProperty("restaurantCount", restaurantCount);
            data.addProperty("guidanceDirectionCount", directionCount);
            data.addProperty("connectedMenuCount", connectedMenuCount);
            data.addProperty("selectedMenuCount", selectedMenuCount);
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
            if (card != null) data.add("selectedCardPresentation", card.safeReport());
            return data;
        }
    }
}
