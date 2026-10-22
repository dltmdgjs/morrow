package com.daniel.health.morrow;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Rect;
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
import com.daniel.health.morrow.ui.MenuNutritionDetailsSheet;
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
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.action.ViewActions.scrollTo;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static androidx.test.espresso.matcher.ViewMatchers.withId;
import static com.daniel.health.morrow.LiveBoundMenuPersonalizationVerificationTest.*;
import static org.junit.Assert.*;

/**
 * Opt-in real, normal-app GPS search for grounded menu reasons. Exactly one default-radius search,
 * no retries or radius expansion. The separately approved external GPS guard owns restoration.
 * Existing session, permissions and both purpose/location agreements are read, never granted.
 * Does not open Main/Live, create missions/plans, sign in/out, or write health records.
 * Own records are read only into memory. The JSON report contains closed statuses/counts/booleans,
 * never Google names/IDs/coordinates, menu text, own record values, credentials or provider bodies.
 * Explicit screenshotsApproved=true allows at most five actual-screen PNGs in app-private files,
 * including the selected menu's genuine calculation and caution sheet when explicitly requested.
 */
@RunWith(AndroidJUnit4.class)
public final class LiveGroundedMenuReasonsVerificationTest {
    public static final String REPORT = "live-grounded-menu-reasons-verification.json";
    private static final Set<String> SCREENSHOTS = Set.of("grounded-reason-overview.png",
            "grounded-reason-card.png", "grounded-reason-menu.png", "grounded-reason-details.png", "grounded-reason-cautions.png");
    private static final Set<String> EXPLANATION_TYPES = Set.of("PROTEIN_PLAN_PROGRESS", "ACTIVITY_PROTEIN_PLAN",
            "CALORIE_PLAN_FIT", "ACTIVITY_CALORIE_PLAN", "NAME_VARIETY", "PREVIOUS_DAY_PROTEIN_PLAN",
            "PREVIOUS_DAY_VARIETY", "PROTEIN_ENERGY_TRADEOFF", "INFORMATION_LIMITED");
    private final JsonObject report = new JsonObject();
    private final Set<String> captured = new LinkedHashSet<>();
    private ActivityScenario<NearbyRestaurantsActivity> host;
    private Context context;
    private LiveDiningPersonalizationEvidence ownEvidence;
    private boolean screenshotsApproved;
    private boolean requirePreviousDayReasons;
    private String checkpoint = "PRECONDITIONS";

    @Test public void existingAccountSearchesOnceAndShowsGroundedReasonsWithoutChangingRecords() throws Exception {
        Bundle args = InstrumentationRegistry.getArguments();
        Assume.assumeTrue("Separate explicit approval is required for real providers and existing own records",
                "true".equalsIgnoreCase(args.getString("verifyLiveGroundedReasons", "false")));
        screenshotsApproved = "true".equalsIgnoreCase(args.getString("screenshotsApproved", "false"));
        boolean requireExerciseAwareReasons = "true".equalsIgnoreCase(args.getString("requireExerciseAwareReasons", "false"));
        requirePreviousDayReasons = "true".equalsIgnoreCase(args.getString("requirePreviousDayReasons", "false"));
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
        ownEvidence = evidence;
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
        report.addProperty("previousDayReasonsRequired", requirePreviousDayReasons);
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
            if (requirePreviousDayReasons) assertTrue(
                    "A compact prior-day nutrient reason and its actual calculation/cautions must all be independently verified",
                    proof.get().get("previousDayFoodAvailable").getAsBoolean()
                            && proof.get().get("previousDayExerciseAvailable").getAsBoolean()
                            && proof.get().get("verifiedPreviousDayNutrientRelationshipCount").getAsInt() > 0
                            && proof.get().get("previousDayExerciseDetailCount").getAsInt() > 0
                            && flag("selectedPreviousDayExplanationActuallyDisplayed")
                            && flag("selectedShortSummaryActuallyDisplayed")
                            && flag("selectedSummaryIsNotRepeated")
                            && flag("selectedMenuDetailsOpened") && flag("selectedDetailsTextMatchesSelection")
                            && flag("selectedDetailsCalculationsPresent") && flag("selectedDetailsCautionsPresent")
                            && flag("selectedGaugeArithmeticMatchesOwnRecords")
                            && flag("selectedCalculationActuallyVisible") && flag("selectedCautionActuallyVisible")
                            && flag("selectedPreviousDayExerciseContextPresentInDetails"));
            String status = report.get("menuPersonalizationStatus").getAsString();
            report.addProperty("qualityOutcome", requirePreviousDayReasons && flag("selectedPreviousDayExplanationActuallyDisplayed")
                    && proof.get().get("verifiedPreviousDayNutrientRelationshipCount").getAsInt() > 0
                    ? "PREVIOUS_DAY_NUTRIENT_REASON_WITH_VERIFIED_CALCULATION_AND_CAUTIONS"
                    : proof.get().get("verifiedExerciseMenuRelationshipCount").getAsInt() > 0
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
            report.addProperty("detailsScreenshotCaptured", captured.contains("grounded-reason-details.png"));
            report.addProperty("cautionsScreenshotCaptured", captured.contains("grounded-reason-cautions.png"));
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
        final int[] chosenScore = {-1};
        host.onActivity(activity -> {
            NearbyRestaurantsActivity.NearbyState state = state(activity);
            for (int index = 0; index < state.result.places.size(); index++) {
                NearbyRestaurantsActivity.Place place = state.result.places.get(index);
                if (desired[0] < 0) desired[0] = index;
                for (NearbyRestaurantsActivity.Menu menu : place.menus) {
                    NearbyRestaurantsActivity.MenuComparisonRanking ranking = state.result.menuPersonalization.forRef(menu.comparisonRef);
                    if (ranking != null && ranking.explanation != null && "RECORD_MENU_GUIDANCE".equals(place.recommendationBasis)) {
                        int score = requirePreviousDayReasons
                                ? "PREVIOUS_DAY_PROTEIN_PLAN".equals(ranking.explanation.type) ? 3
                                : previousDayAware(ranking.explanation.type) ? 2 : exerciseAware(ranking.explanation.type) ? 1 : 0
                                : exerciseAware(ranking.explanation.type) ? 1 : 0;
                        if (menuRef[0] == null || score > chosenScore[0]) {
                            desired[0] = index; menuRef[0] = menu.comparisonRef;
                            chosenScore[0] = score;
                        }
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
        final AtomicBoolean previousExplanationVisible = new AtomicBoolean();
        final AtomicBoolean shortExplanationVisible = new AtomicBoolean();
        final AtomicReference<NearbyRestaurantsActivity.MenuComparisonRanking> selectedRanking = new AtomicReference<>();
        final AtomicReference<NearbyRestaurantsActivity.Menu> selectedMenu = new AtomicReference<>();
        final AtomicReference<View> selectedDetails = new AtomicReference<>();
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
                View details = find(item, view -> "menu-personalization-details".equals(view.getTag()));
                assertNotNull("Original facts must remain accessible through details", details);
                for (String caution : ranking.explanation.tradeoffs) assertNull("Comparison caveats belong only in details",
                        find(item, view -> view instanceof TextView && caution.contentEquals(((TextView) view).getText())));
                for (String detail : ranking.explanation.details) assertNull("Calculations belong only in details",
                        find(item, view -> view instanceof TextView && detail.contentEquals(((TextView) view).getText())));
                explanationVisible.set(true);
                exerciseExplanationVisible.set(exerciseAware(ranking.explanation.type));
                previousExplanationVisible.set(previousDayAware(ranking.explanation.type) && ranking.explanation.summary.contains("어제"));
                shortExplanationVisible.set(ranking.explanation.summary.codePointCount(0, ranking.explanation.summary.length()) <= 120
                        && !ranking.explanation.summary.contains("\n"));
                selectedRanking.set(ranking); selectedDetails.set(details); selectedMenu.set(target);
                report.addProperty("selectedMenuExplanationType", safeExplanationType(ranking.explanation.type));
                report.addProperty("selectedSummaryIsNotRepeated", countText(root, ranking.explanation.summary) == 1);
            }
            menuVisible.set(true); scrollViewToTop(root, item);
        });
        report.addProperty("selectedMenuActuallyDisplayed", menuVisible.get());
        report.addProperty("selectedGroundedExplanationActuallyDisplayed", explanationVisible.get());
        report.addProperty("selectedExerciseAwareExplanationActuallyDisplayed", exerciseExplanationVisible.get());
        report.addProperty("selectedPreviousDayExplanationActuallyDisplayed", previousExplanationVisible.get());
        report.addProperty("selectedShortSummaryActuallyDisplayed", shortExplanationVisible.get());
        if (menuVisible.get()) capture("grounded-reason-menu.png");
        if (requirePreviousDayReasons && selectedRanking.get() != null && selectedDetails.get() != null)
            verifySelectedDetailsSheet(selectedRanking.get(), selectedMenu.get(), selectedDetails.get());
    }

    private void verifySelectedDetailsSheet(NearbyRestaurantsActivity.MenuComparisonRanking ranking,
            NearbyRestaurantsActivity.Menu menu, View detailsButton) throws Exception {
        checkpoint = "OPEN_SELECTED_MENU_DETAILS";
        AtomicReference<View> dialogRoot = new AtomicReference<>();
        AtomicReference<MenuNutritionDetailsSheet.Model> expected = new AtomicReference<>();
        AtomicBoolean opened = new AtomicBoolean();
        host.onActivity(activity -> {
            expected.set(MenuDetailContent.create(true, state(activity).result.personalization, menu, ranking));
            opened.set(detailsButton.performClick());
        });
        report.addProperty("selectedMenuDetailsOpened", opened.get());
        assertTrue("The existing selected menu details action must open normally", opened.get());
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        try {
            checkpoint = "MATCH_SELECTED_MENU_DETAILS_SHEET";
            // Match only a public fixed button ID. No raw health/menu text appears in matcher descriptions.
            onView(withId(android.R.id.button1)).inRoot(isDialog()).check((button, missing) -> {
                boolean anchor = missing == null && button != null;
                report.addProperty("selectedDetailsDialogAnchorFound", anchor);
                assertTrue("The actual app-owned detail sheet must contain its close action", anchor);
                View root = button.getRootView();
                dialogRoot.set(root);
                report.addProperty("selectedDetailsDialogFocused", root.isAttachedToWindow() && root.hasWindowFocus());
                assertTrue("Only the selected compact sheet may be inspected", find(root,
                        view -> "menu-detail-sheet".equals(view.getTag())) != null);
                assertTaggedText(root, "menu-detail-summary", ranking.explanation.summary);
            });
            checkpoint = "VERIFY_SELECTED_NUTRIENT_GAUGES";
            boolean arithmetic = ownEvidence.displayedNutritionMatchesOwnRecords(expected.get().rows, menu, ranking.explanation.type);
            report.addProperty("selectedGaugeArithmeticMatchesOwnRecords", arithmetic);
            assertTrue("Every displayed nutrient operand, goal and separate prior-day value must match independent own records", arithmetic);
            for (MenuNutritionDetailsSheet.Row row : expected.get().rows) {
                onView(withId(android.R.id.button1)).inRoot(isDialog()).check((button, missing) -> {
                    View root = button.getRootView(); String prefix = "menu-detail-" + row.key;
                    assertTaggedText(root, prefix + "-projected", row.projected == null ? "합계 미확인" : quantity(row.projected, row.unit));
                    assertTaggedText(root, prefix + "-target", row.target == null ? "목표 미확인" : "/ 목표 " + quantity(row.target, row.unit));
                    assertTaggedText(root, prefix + "-recorded", "오늘 " + (row.recorded == null ? "미확인" : quantity(row.recorded, row.unit)));
                    assertTaggedText(root, prefix + "-menu", "이 메뉴 " + (row.menu == null ? "미공개" : "+" + quantity(row.menu, row.unit)));
                    if (row.previousDay != null) assertTaggedText(root, prefix + "-previous", "어제 기록 " + quantity(row.previousDay, row.unit));
                    assertTrue("A matching two-part decorative gauge must exist", find(root,
                            view -> ("menu-detail-gauge-" + row.key).equals(view.getTag())) != null);
                });
            }
            report.addProperty("selectedDetailsCalculationsPresent", true);
            View firstGauge = find(dialogRoot.get(), view -> ("menu-detail-row-" + expected.get().rows.get(0).key).equals(view.getTag()));
            scrollSheetViewIntoView(firstGauge);
            report.addProperty("selectedCalculationActuallyVisible", true);
            capture("grounded-reason-details.png", dialogRoot.get());
            checkpoint = "VERIFY_SELECTED_COMPACT_NOTES";
            assertTrue("The compact sheet must retain its applicable caution groups", !expected.get().notes.isEmpty());
            onView(withId(android.R.id.button1)).inRoot(isDialog()).check((button, missing) -> {
                for (String note : expected.get().notes) assertTaggedText(button.getRootView(), "menu-detail-note", "• " + note);
                for (String highlight : expected.get().highlights) assertTaggedText(button.getRootView(), "menu-detail-highlight", "• " + highlight);
            });
            View note = find(dialogRoot.get(), view -> "menu-detail-note".equals(view.getTag()));
            scrollSheetViewIntoView(note);
            report.addProperty("selectedDetailsCautionsPresent", true);
            report.addProperty("selectedCautionActuallyVisible", true);
            capture("grounded-reason-cautions.png", dialogRoot.get());
            checkpoint = "VERIFY_COLLAPSED_ORIGINAL_EVIDENCE";
            AtomicReference<String> actualMessage = new AtomicReference<>();
            onView(withId(android.R.id.button1)).inRoot(isDialog()).check((button, missing) -> {
                View root = button.getRootView(); View original = find(root, view -> "menu-detail-evidence-body".equals(view.getTag()));
                assertTrue("Original facts must start folded", original != null && original.getVisibility() == View.GONE);
                View toggle = find(root, view -> "menu-detail-evidence-toggle".equals(view.getTag()));
                assertTrue("The user must be able to expand original facts", toggle != null && toggle.performClick());
                assertTrue("Expanded original facts must remain accessible", original.getVisibility() == View.VISIBLE && original instanceof TextView);
                actualMessage.set(((TextView) original).getText().toString());
            });
            String raw = actualMessage.get();
            boolean exact = ranking.detailText().equals(raw);
            boolean facts = ranking.explanation.details.stream().allMatch(raw::contains)
                    && ranking.explanation.tradeoffs.stream().allMatch(raw::contains) && ranking.limitations.stream().allMatch(raw::contains);
            boolean previousExercise = previousDayAware(ranking.explanation.type) && ranking.explanation.details.stream()
                    .anyMatch(line -> line.startsWith("어제") && line.contains("분") && line.contains("소모"))
                    && !expected.get().highlights.isEmpty();
            report.addProperty("selectedDetailsMessageViewMatched", exact);
            report.addProperty("selectedDetailsTextMatchesSelection", exact && facts);
            report.addProperty("selectedPreviousDayExerciseContextPresentInDetails", previousExercise);
            assertTrue("Compaction must never erase the exact verified underlying facts", exact && facts);
        } finally {
            if (dialogRoot.get() != null) {
                onView(withId(android.R.id.button1)).inRoot(isDialog()).perform(scrollTo(), click());
                InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            }
        }
    }

    private static String quantity(java.math.BigDecimal value, String unit) {
        return value.stripTrailingZeros().toPlainString() + (unit.isEmpty() ? "" : " " + unit);
    }
    private static void assertTaggedText(View root, String tag, String expected) {
        assertTrue("The actual tagged value must match the selected source", find(root, view -> tag.equals(view.getTag())
                && view instanceof TextView && expected.contentEquals(((TextView) view).getText())) != null);
    }
    private void scrollSheetViewIntoView(View view) {
        assertTrue("The actual selected component must exist", view != null);
        host.onActivity(activity -> view.requestRectangleOnScreen(new Rect(0, 0, view.getWidth(), view.getHeight()), true));
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        host.onActivity(activity -> {
            Rect visible = new Rect();
            assertTrue("The component must be fully visible before capture", view.isShown() && view.getLocalVisibleRect(visible)
                    && visible.contains(new Rect(0, 0, view.getWidth(), view.getHeight())));
        });
    }

    private int selectedIndex() { final int[] index = {-1}; host.onActivity(activity -> index[0] = state(activity).selectedIndex()); return index[0]; }
    private static boolean exerciseAware(String type) { return "ACTIVITY_PROTEIN_PLAN".equals(type) || "ACTIVITY_CALORIE_PLAN".equals(type); }
    private static boolean previousDayAware(String type) { return "PREVIOUS_DAY_PROTEIN_PLAN".equals(type) || "PREVIOUS_DAY_VARIETY".equals(type); }
    static String safeExplanationType(String type) { return type != null && EXPLANATION_TYPES.contains(type) ? type : "UNKNOWN"; }
    private boolean flag(String key) { return report.has(key) && report.get(key).isJsonPrimitive() && report.get(key).getAsBoolean(); }
    private static int countText(View root, String text) {
        int count = root instanceof TextView && text.contentEquals(((TextView) root).getText()) ? 1 : 0;
        if (root instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) root;
            for (int index = 0; index < group.getChildCount(); index++) count += countText(group.getChildAt(index), text);
        }
        return count;
    }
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
        capture(filename, null);
    }
    private void capture(String filename, View dialogRoot) throws Exception {
        if (!screenshotsApproved || captured.contains(filename)) return;
        assertTrue("Only the five explicitly approved filenames are allowed", SCREENSHOTS.contains(filename) && captured.size() < 5);
        InstrumentationRegistry.getInstrumentation().waitForIdleSync(); SystemClock.sleep(450);
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        host.onActivity(activity -> assertTrue("Only the focused actual Nearby screen or its selected detail sheet may be captured",
                !activity.isFinishing() && !activity.isDestroyed() && (dialogRoot == null ? activity.hasWindowFocus()
                        : dialogRoot != activity.getWindow().getDecorView() && dialogRoot.isAttachedToWindow()
                        && dialogRoot.getWindowToken() != null && dialogRoot.hasWindowFocus())));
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
