package com.daniel.health.morrow;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Base64;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.LinearLayout;
import androidx.lifecycle.ViewModelProvider;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.lifecycle.ActivityLifecycleCallback;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;
import com.daniel.health.morrow.data.NearbyLocationConsent;
import com.daniel.health.morrow.data.MenuSourceLinks;
import com.daniel.health.morrow.remote.ApiError;
import com.daniel.health.morrow.remote.HealthGateway;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import org.junit.Assume;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

/**
 * Human-approved, opt-in real account/Retrofit/provider/card check at an explicit public test
 * location. This is NOT GPS-acquisition E2E: the emulator's location is never read or changed.
 * Supply verifyLiveBoundMenuPersonalization=true, the exact reviewed verifiedPlaceId, verified
 * public latitude/longitude and radiusMeters=100 or 300. No default coordinates are provided.
 * Optional verifiedBrandId permits a public-location target from the newly added brand allowlist;
 * every returned target menu must then carry that brand and BRAND_STANDARD, never branch sales.
 * Existing location and meal-guidance v2 agreements are required; this verifier never grants
 * consent, signs in/out, opens Main/Live, or writes health records. Only one search is initiated.
 * Reports contain only statuses/counts/radius/booleans; widget captures remain app-private.
 */
@RunWith(AndroidJUnit4.class)
public final class LiveBoundMenuPersonalizationVerificationTest {
    public static final String REPORT = "live-bound-menu-personalization-verification.json";
    public static final String BRAND_STANDARD_REPORT = "live-brand-standard-target-verification.json";
    private static final String REVIEWED_PLACE = "ChIJQ5xu5q-7fDURtW8RnhgJlX0";
    private static final Set<String> NEW_BRAND_IDS = Set.of("bonjuk-kr", "bonjuk-bibimbap-kr", "boncity-kr",
            "bonseolleongtang-kr", "eggdrop-kr", "hansot", "isaac-toast-kr", "lotteria-kr",
            "nobrandburger-kr", "pokeallday", "preppers-kr", "slowcali");
    private static final long WAIT_MS = 60_000;
    private final JsonObject report = new JsonObject();
    private Context context;
    private HealthGateway api;
    private ActivityScenario<NearbyRestaurantsActivity> host;
    private String checkpoint = "PRECONDITIONS";
    private String verifiedPlaceId;
    private String verifiedBrandId;
    private double latitude, longitude;
    private int radiusMeters;
    private Snapshot observed;
    private LiveDiningPersonalizationEvidence personalizationEvidence;

    @Test public void existingAccountGetsRealBoundMenuComparisonWithoutChangingDeviceLocation() throws Exception {
        Bundle arguments = InstrumentationRegistry.getArguments();
        Assume.assumeTrue("Explicit human-approved public-location/provider verification is required",
                "true".equalsIgnoreCase(arguments.getString("verifyLiveBoundMenuPersonalization", "false")));
        verifiedPlaceId = arguments.getString("verifiedPlaceId", "").trim();
        verifiedBrandId = arguments.getString("verifiedBrandId", "").trim();
        String lat = arguments.getString("latitude", "").trim(), lng = arguments.getString("longitude", "").trim();
        String radius = arguments.getString("radiusMeters", "").trim();
        if (verifiedBrandId.isEmpty()) {
            assertTrue("The exact reviewed place must be supplied explicitly", REVIEWED_PLACE.equals(verifiedPlaceId));
        } else {
            assertTrue("Only an explicitly reviewed newly added brand may be targeted", NEW_BRAND_IDS.contains(verifiedBrandId));
            assertTrue("A bounded public provider place identifier is required", verifiedPlaceId.matches("[A-Za-z0-9_-]{10,200}"));
        }
        assertTrue("Verified public coordinates and radius must be supplied explicitly", !lat.isEmpty() && !lng.isEmpty() && !radius.isEmpty());
        try { latitude = Double.parseDouble(lat); longitude = Double.parseDouble(lng); radiusMeters = Integer.parseInt(radius); }
        catch (NumberFormatException invalid) { throw new AssertionError("Public test coordinates and radius are invalid"); }
        assertTrue("Public coordinates must be finite and in range", NearbyRestaurantsActivity.Place.validCoordinates(latitude, longitude));
        assertTrue("The explicit public-location check permits only 100 or 300 metres", radiusMeters == 100 || radiusMeters == 300);

        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("Only the existing normal development app is allowed", "com.daniel.health.morrow", context.getPackageName());
        assertTrue("Normal debug and explicit meal-guidance rollout are required", BuildConfig.DEBUG && BuildConfig.MEAL_GUIDANCE_ENABLED);
        assertTrue("The normal configured Maps surface is required", BuildConfig.MAPS_CONFIGURED);
        assertEquals("Only the existing local development service is allowed", "http://10.0.2.2:8080/", BuildConfig.API_BASE_URL);
        Assume.assumeTrue("An existing location agreement is required; this verifier never grants it", new NearbyLocationConsent(context).isGranted());
        Assume.assumeTrue("Existing foreground location permission is required; this verifier never requests it",
                context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
                        || context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED);
        // Read without creating/recovering a key before the normal gateway can touch the envelope.
        Identity before = readOnlyIdentity();
        Assume.assumeTrue("Existing v2 purpose agreement is required; declined/older consent is never upgraded",
                before.mealGuidanceConsentVersion == HealthGateway.MEAL_GUIDANCE_CONSENT_VERSION);
        api = HealthGateway.get(context);
        assertTrue("The existing authenticated account is required", api.hasSession() && before.memberId == api.memberId());
        Assume.assumeTrue("Automatic recommendation consent must already be valid", api.hasMealGuidanceConsent());
        final BooleanSupplier session = api.sessionValidity();
        final boolean manualConsent = api.hasMenuComparisonConsent();
        final String recordsBefore = recordFingerprint();
        if ("true".equalsIgnoreCase(arguments.getString("verifyPersonalizationEvidence", "false")))
            personalizationEvidence = LiveDiningPersonalizationEvidence.capture(api);
        AtomicBoolean unrelatedActivity = new AtomicBoolean();
        AtomicBoolean defaultGpsSearchSuppressed = new AtomicBoolean();
        ActivityLifecycleCallback observer = (activity, stage) -> {
            if (stage == Stage.CREATED && activity instanceof NearbyRestaurantsActivity) {
                // onCreate sets this pending bit; suppress it before onResume posts GPS work.
                // No saved agreement, location-provider state or production code is changed.
                state((NearbyRestaurantsActivity) activity).initialSearchPending = false;
                defaultGpsSearchSuppressed.set(true);
            }
            if ((stage == Stage.CREATED || stage == Stage.STARTED || stage == Stage.RESUMED)
                    && (activity instanceof MainActivity || activity instanceof LiveActivity
                    || activity instanceof WelcomeActivity || activity instanceof AuthActivity)) unrelatedActivity.set(true);
        };
        ActivityLifecycleMonitorRegistry.getInstance().addLifecycleCallback(observer);
        report.addProperty("explicitPublicLocationTest", true);
        report.addProperty("mode", verifiedBrandId.isEmpty() ? "EXACT_REVIEWED_BRANCH_PUBLIC_LOCATION"
                : "BRAND_STANDARD_PUBLIC_LOCATION_TARGET");
        if (!verifiedBrandId.isEmpty()) {
            report.addProperty("verifiedBrandId", verifiedBrandId);
            report.addProperty("boundBrandStandardContractVerified", false);
        }
        report.addProperty("gpsAcquisitionE2E", false);
        report.addProperty("deviceLocationChangesIssuedByTest", 0);
        report.addProperty("healthRecordWritesIssuedByTest", 0);
        report.addProperty("loginLogoutRequestsIssuedByTest", 0);
        report.addProperty("searchInvocationsIssuedByTest", 0);
        report.addProperty("radiusMeters", radiusMeters);
        boolean passed = false;
        try {
            checkpoint = "LAUNCH_AND_SUPPRESS_GPS";
            host = ActivityScenario.launch(new Intent(context, NearbyRestaurantsActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
            assertTrue("The default GPS search must be suppressed before the first resume", defaultGpsSearchSuppressed.get());
            host.onActivity(activity -> {
                NearbyRestaurantsActivity.NearbyState value = state(activity);
                assertTrue("No initial provider request or location stage may have started", value.request == null
                        && value.stage == NearbyRestaurantsActivity.Stage.READY && !value.initialSearchPending);
                assertTrue("No earlier search coordinates may be retained", Double.isNaN(value.latitude) && Double.isNaN(value.longitude));
                value.radiusMeters = radiusMeters;
                value.search(api, latitude, longitude); // Normal app transport and parsing, never a fixture response.
            });
            report.addProperty("searchInvocationsIssuedByTest", 1);
            checkpoint = "ACTUAL_RESPONSE";
            awaitResult();
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            // Always observe both independent stages and the actual connected card before
            // asserting READY. A guidance failure must not hide a successful menu comparison.
            checkpoint = "BOUND_MENU_OBSERVATION";
            host.onActivity(activity -> observed = new Snapshot(state(activity), verifiedPlaceId));
            if (personalizationEvidence != null) {
                AtomicReference<JsonObject> proof = new AtomicReference<>();
                host.onActivity(activity -> proof.set(personalizationEvidence.observe(state(activity).result)));
                report.add("recordEvidenceVerification", proof.get());
            }
            report.add("result", observed.safeReport());
            capture("restaurant-map-section", capturePrefix() + "-overview.png");
            if (observed.boundPlaceReturned) {
                selectBoundCard();
                host.onActivity(activity -> observed.observeCard(activity, state(activity)));
                report.add("result", observed.safeReport());
                capture("restaurant-swipe-card", capturePrefix() + "-card.png");
            }
            checkpoint = "BOUND_PLACE";
            assertTrue("The exact reviewed place was not returned within the explicit public search radius", observed.boundPlaceReturned);
            checkpoint = "BOUND_MENU_CONNECTION";
            assertTrue("The bound place must return one to three public-facts menus", observed.publicFactsMenuCount > 0
                    && observed.publicFactsMenuCount <= 3 && observed.boundMenusArePublicFacts && observed.sourceProseAbsent);
            if (!verifiedBrandId.isEmpty()) {
                host.onActivity(activity -> {
                    NearbyRestaurantsActivity.Place target = null;
                    for (NearbyRestaurantsActivity.Place place : state(activity).result.places)
                        if (verifiedPlaceId.equals(place.placeId)) target = place;
                    assertNotNull("The real public-location target must remain in the response", target);
                    assertFalse("The newly added brand must have actual connected menus", target.menus.isEmpty());
                    for (NearbyRestaurantsActivity.Menu menu : target.menus)
                        assertTrue("Every target menu must retain its expected standard brand contract",
                                verifiedBrandId.equals(menu.brandId) && "BRAND_STANDARD".equals(menu.menuScope));
                });
                report.addProperty("boundBrandStandardContractVerified", true);
            }
            checkpoint = "AUTOMATIC_MENU_COMPARISON";
            assertTrue("Automatic comparison did not produce valid selections", "COMPARED".equals(observed.menuStatus)
                    && observed.selectionCount > 0 && observed.selectionCount <= 3 && observed.selectedRefsValid && observed.boundSelectionCount > 0);
            assertTrue("The bound card did not retain its personalized ranking/basis", observed.personalizedOrder && observed.boundCardPersonalized);
            checkpoint = "BOUND_CARD_PRESENTATION";
            assertTrue("The real card must show public menu facts separately from automatic reasons", observed.boundCardSelected
                    && observed.publicFactsLabelVisible && observed.menuNamesVisible && observed.automaticPriorityVisible
                    && observed.automaticReasonVisible && observed.automaticDetailsVisible && observed.knownNutritionVisible
                    && observed.portionVisible && observed.menuSourcesVisible && observed.namesOnlyNoteCorrect
                    && observed.redundantPanelsAbsent);
            if (!verifiedBrandId.isEmpty()) assertTrue("Brand standards must not claim confirmed branch sales",
                    observed.brandStandardMenuPresent && observed.brandStandardLabelVisible && observed.branchVariationNoticeVisible);
            checkpoint = "MEAL_GUIDANCE";
            assertTrue("Meal guidance was observed independently but did not become READY", "READY".equals(observed.guidanceStatus)
                    && observed.directionCount > 0 && observed.directionCount <= 2);
            if (personalizationEvidence != null) {
                assertTrue("Existing profile and records must match the actual personalization snapshot",
                        report.getAsJsonObject("recordEvidenceVerification").get("savedGoalAndAggregatesMatch").getAsBoolean());
            }
            checkpoint = "PRESERVATION";
            assertTrue("Account/session must be preserved across permitted token rotation", session.getAsBoolean() && before.sameSession(readOnlyIdentity()));
            assertTrue("Location agreement and separate manual consent must stay unchanged", new NearbyLocationConsent(context).isGranted()
                    && manualConsent == api.hasMenuComparisonConsent() && api.hasMealGuidanceConsent());
            assertTrue("The read-only seven-day health-record comparison must stay unchanged", recordsBefore.equals(recordFingerprint()));
            assertFalse("No unrelated app screen may initiate additional AI/mission work", unrelatedActivity.get());
            passed = true;
        } finally {
            boolean preservationCompleted = false;
            boolean preservationOk = false;
            try {
                boolean account = session.getAsBoolean() && before.sameSession(readOnlyIdentity());
                boolean location = new NearbyLocationConsent(context).isGranted();
                boolean manual = manualConsent == api.hasMenuComparisonConsent();
                boolean automatic = api.hasMealGuidanceConsent();
                boolean records = recordsBefore.equals(recordFingerprint());
                report.addProperty("sameAccountAndSession", account);
                report.addProperty("locationConsentPreserved", location);
                report.addProperty("manualComparisonConsentPreserved", manual);
                report.addProperty("automaticGuidanceConsentPreserved", automatic);
                report.addProperty("recentSevenDayHealthRecordsUnchanged", records);
                preservationCompleted = true;
                preservationOk = account && location && manual && automatic && records && !unrelatedActivity.get();
            } catch (Exception | AssertionError unavailable) {
                report.addProperty("preservationChecksCompleted", false);
            }
            report.addProperty("preservationChecksCompleted", preservationCompleted);
            report.addProperty("defaultGpsSearchSuppressed", defaultGpsSearchSuppressed.get());
            report.addProperty("unrelatedMainOrLiveOpened", unrelatedActivity.get());
            report.addProperty("passed", passed && preservationCompleted && preservationOk);
            report.addProperty("lastCheckpoint", checkpoint);
            if (observed == null && host != null) {
                try { host.onActivity(activity -> observed = new Snapshot(state(activity), verifiedPlaceId)); }
                catch (RuntimeException unavailable) { /* The bounded failure checkpoint remains reportable. */ }
            }
            if (observed != null) report.add("result", observed.safeReport());
            try { writeReport(); }
            finally {
                ActivityLifecycleMonitorRegistry.getInstance().removeLifecycleCallback(observer);
                // Navigation history was cleared at launch, so closing returns to the launcher,
                // not a previous Main/Live screen. No app data or saved session is erased.
                if (host != null) host.close();
            }
            if (passed && (!preservationCompleted || !preservationOk))
                throw new AssertionError("Final preservation checks could not confirm an unchanged existing account and records");
        }
    }

    private void awaitResult() {
        long until = SystemClock.uptimeMillis() + WAIT_MS;
        do {
            AtomicReference<String> stage = new AtomicReference<>();
            host.onActivity(activity -> stage.set(state(activity).stage.name()));
            if ("RESULTS".equals(stage.get())) return;
            if (List.of("ERROR", "UNAUTHORIZED", "DENIED", "LOCATION_OFF", "TIMEOUT", "STOPPED").contains(stage.get()))
                throw new AssertionError("The actual public-location search stopped before results");
            SystemClock.sleep(250);
        } while (SystemClock.uptimeMillis() < until);
        throw new AssertionError("The actual public-location search exceeded its bounded wait");
    }

    private void selectBoundCard() {
        final int[] target = {-1};
        host.onActivity(activity -> {
            List<NearbyRestaurantsActivity.Place> places = state(activity).result.places;
            for (int index = 0; index < places.size(); index++) if (verifiedPlaceId.equals(places.get(index).placeId)) target[0] = index;
        });
        assertTrue("The bound card must be part of the actual response", target[0] >= 0);
        while (selectedIndex() != target[0]) {
            int before = selectedIndex();
            host.onActivity(activity -> {
                View deck = find(activity.getWindow().getDecorView(), view -> "restaurant-swipe-deck".equals(view.getTag()));
                assertNotNull("The actual card deck is required", deck);
                assertTrue("The bound card must be reachable through the normal UI navigation", deck.performAccessibilityAction(
                        before < target[0] ? AccessibilityNodeInfo.ACTION_SCROLL_FORWARD : AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD, null));
            });
            await(() -> selectedIndex() != before, 5_000, "Card navigation did not settle");
        }
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        host.onActivity(activity -> {
            View root = activity.getWindow().getDecorView();
            View deck = find(root, view -> "restaurant-swipe-deck".equals(view.getTag()));
            ScrollView scroll = (ScrollView) find(root, view -> view instanceof ScrollView);
            assertNotNull("The bound card scroll viewport must exist", scroll); assertNotNull(deck);
            int[] cardPosition = new int[2], viewport = new int[2];
            deck.getLocationOnScreen(cardPosition); scroll.getLocationOnScreen(viewport);
            scroll.scrollBy(0, cardPosition[1] - viewport[1]);
        });
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
    }

    private int selectedIndex() { final int[] result = {-1}; host.onActivity(activity -> result[0] = state(activity).selectedIndex()); return result[0]; }

    private Identity readOnlyIdentity() {
        return readOnlyIdentity(context);
    }

    /** Shared with the opt-in current-GPS verifier; this never creates or recovers a key. */
    static Identity readOnlyIdentity(Context context) {
        byte[] plaintext = null;
        try {
            String encrypted = context.getSharedPreferences("morrow_remote_session_v1", Context.MODE_PRIVATE).getString("encrypted_session", null);
            if (encrypted == null) throw new IllegalStateException();
            ByteBuffer payload = ByteBuffer.wrap(Base64.decode(encrypted, Base64.NO_WRAP));
            int size = payload.getInt(); if (size != 12 || payload.remaining() <= size + 16) throw new IllegalStateException();
            byte[] iv = new byte[size]; payload.get(iv); byte[] ciphertext = new byte[payload.remaining()]; payload.get(ciphertext);
            KeyStore keys = KeyStore.getInstance("AndroidKeyStore"); keys.load(null);
            java.security.Key existing = keys.getKey("morrow_remote_session_aes_v1", null);
            if (!(existing instanceof SecretKey)) throw new IllegalStateException();
            Cipher decrypt = Cipher.getInstance("AES/GCM/NoPadding"); decrypt.init(Cipher.DECRYPT_MODE, existing, new GCMParameterSpec(128, iv));
            decrypt.updateAAD(("morrow-session-v1|" + BuildConfig.API_BASE_URL).getBytes(StandardCharsets.UTF_8));
            plaintext = decrypt.doFinal(ciphertext);
            Identity identity = new Gson().fromJson(new String(plaintext, StandardCharsets.UTF_8), Identity.class);
            if (identity == null || identity.memberId <= 0 || identity.sessionKey == null || identity.refreshExpiresAt <= System.currentTimeMillis())
                throw new IllegalStateException();
            return identity;
        } catch (Exception invalid) { throw new AssertionError("Existing secure session is unavailable; this verifier did not change it"); }
        finally { if (plaintext != null) Arrays.fill(plaintext, (byte) 0); }
    }

    /** Existing read-only seven-day check; identities, actual records and hashes never leave memory. */
    private String recordFingerprint() throws Exception {
        return recordFingerprint(api);
    }

    static String recordFingerprint(HealthGateway api) throws Exception {
        LocalDate end = LocalDate.now(ZoneId.of("Asia/Seoul")), start = end.minusDays(6);
        StringBuilder records = new StringBuilder();
        for (int kind = 0; kind < 3; kind++) {
            AtomicReference<JsonArray> values = new AtomicReference<>(); AtomicBoolean failed = new AtomicBoolean();
            HealthGateway.Callback<JsonArray> callback = new HealthGateway.Callback<JsonArray>() {
                @Override public void onSuccess(JsonArray data) { values.set(data); }
                @Override public void onError(ApiError error) { failed.set(true); }
            };
            if (kind == 0) api.foods(start, end, callback);
            else if (kind == 1) api.exercises(start, end, callback);
            else api.weights(start, end, callback);
            await(() -> values.get() != null || failed.get(), 15_000, "Read-only record verification timed out");
            assertFalse("Read-only record verification failed", failed.get()); records.append(values.get().toString());
        }
        return Arrays.toString(java.security.MessageDigest.getInstance("SHA-256").digest(records.toString().getBytes(StandardCharsets.UTF_8)));
    }

    private void capture(String tag, String filename) throws Exception {
        host.onActivity(activity -> {
            View widget = find(activity.getWindow().getDecorView(), view -> tag.equals(view.getTag()));
            if (widget == null || widget.getWidth() <= 0 || widget.getHeight() <= 0) return;
            Bitmap image = Bitmap.createBitmap(widget.getWidth(), Math.min(widget.getHeight(), 4096), Bitmap.Config.ARGB_8888);
            try {
                widget.draw(new Canvas(image));
                try (FileOutputStream output = new FileOutputStream(new File(context.getFilesDir(), filename))) {
                    assertTrue("Private widget evidence must save", image.compress(Bitmap.CompressFormat.PNG, 100, output));
                }
            } catch (Exception unavailable) { throw new AssertionError("Private widget evidence could not be saved"); }
            finally { image.recycle(); }
        });
    }

    private void writeReport() throws Exception {
        String filename = verifiedBrandId == null || verifiedBrandId.isEmpty() ? REPORT : BRAND_STANDARD_REPORT;
        try (FileOutputStream output = new FileOutputStream(new File(context.getFilesDir(), filename))) {
            output.write(new GsonBuilder().setPrettyPrinting().create().toJson(report).getBytes(StandardCharsets.UTF_8));
        }
    }

    private String capturePrefix() {
        return verifiedBrandId == null || verifiedBrandId.isEmpty() ? "live-bound-menu" : "live-brand-standard-target-" + verifiedBrandId;
    }
    static void await(BooleanSupplier ready, long duration, String safeFailure) {
        long until = SystemClock.uptimeMillis() + duration;
        do { if (ready.getAsBoolean()) return; SystemClock.sleep(100); } while (SystemClock.uptimeMillis() < until);
        throw new AssertionError(safeFailure);
    }
    static NearbyRestaurantsActivity.NearbyState state(NearbyRestaurantsActivity activity) {
        return new ViewModelProvider(activity).get(NearbyRestaurantsActivity.NearbyState.class);
    }
    static View find(View root, Predicate<View> predicate) {
        ArrayDeque<View> pending = new ArrayDeque<>(); pending.add(root);
        while (!pending.isEmpty()) {
            View view = pending.removeFirst(); if (predicate.test(view)) return view;
            if (view instanceof ViewGroup) for (int index = 0; index < ((ViewGroup) view).getChildCount(); index++) pending.add(((ViewGroup) view).getChildAt(index));
        }
        return null;
    }
    private static boolean hasTag(View root, String tag) { return find(root, view -> tag.equals(view.getTag())) != null; }
    private static boolean hasText(View root, String text) { return find(root, view -> view instanceof TextView && text.contentEquals(((TextView) view).getText())) != null; }

    /** Independently retain every displayed menu's safe URL/name binding, without opening a browser. */
    static boolean consolidatedMenuSourcesMatch(View card, List<NearbyRestaurantsActivity.Menu> menus) {
        if (card == null || menus == null || menus.isEmpty()) return false;
        Map<String, Set<String>> expectedMenu = new LinkedHashMap<>(), expectedNutrition = new LinkedHashMap<>();
        for (int index = 0; index < Math.min(3, menus.size()); index++) {
            NearbyRestaurantsActivity.Menu menu = menus.get(index);
            if (menu == null) continue;
            String name = menu.name.replaceAll("[\\p{Cc}\\p{Cf}]", " ").replaceAll("\\s+", " ").trim();
            String menuUrl = MenuSourceLinks.safeUrl(menu.sourceUrl), nutritionUrl = MenuSourceLinks.safeUrl(menu.nutritionSourceUrl);
            if (menuUrl != null) expectedMenu.computeIfAbsent(menuUrl, ignored -> new LinkedHashSet<>()).add(name);
            // An explicitly absent nutrition URL is not replaced with the menu URL.
            if (nutritionUrl != null) expectedNutrition.computeIfAbsent(nutritionUrl, ignored -> new LinkedHashSet<>()).add(name);
        }
        RestaurantMenuSources actual = RestaurantMenuSources.from(menus);
        if (!sourceBindingsEqual(expectedMenu, actual.menu) || !sourceBindingsEqual(expectedNutrition, actual.nutrition)) return false;
        View footer = find(card, view -> "restaurant-menu-sources-footer".equals(view.getTag()));
        if (expectedMenu.isEmpty() && expectedNutrition.isEmpty())
            return footer == null && hasTag(card, "restaurant-menu-sources-missing");
        if (!(footer instanceof LinearLayout) || ((LinearLayout) footer).getOrientation() != LinearLayout.HORIZONTAL
                || footer.getParent() != card || count(card, view -> "restaurant-menu-sources-footer".equals(view.getTag())) != 1) return false;
        ViewGroup cardGroup = (ViewGroup) card;
        if (cardGroup.getChildAt(cardGroup.getChildCount() - 1) != footer) return false;
        View menuButton = find(card, view -> "restaurant-menu-source-menu".equals(view.getTag()));
        View nutritionButton = find(card, view -> "restaurant-menu-source-nutrition".equals(view.getTag()));
        if (!sourceActionMatches(card, footer, menuButton, "restaurant-menu-source-menu", "메뉴 출처 보기", !expectedMenu.isEmpty())
                || !sourceActionMatches(card, footer, nutritionButton, "restaurant-menu-source-nutrition", "영양 정보 출처 보기", !expectedNutrition.isEmpty())) return false;
        if (menuButton != null && nutritionButton != null && menuButton.getHeight() > 0 && nutritionButton.getHeight() > 0
                && (menuButton.getTop() != nutritionButton.getTop() || menuButton.getBottom() != nutritionButton.getBottom())) return false;
        // No obsolete per-menu buttons or hidden duplicate actions are allowed.
        return count(card, view -> view instanceof TextView && "메뉴 출처 보기".contentEquals(((TextView) view).getText())) == (expectedMenu.isEmpty() ? 0 : 1)
                && count(card, view -> view instanceof TextView && "영양 정보 출처 보기".contentEquals(((TextView) view).getText())) == (expectedNutrition.isEmpty() ? 0 : 1);
    }

    private static boolean sourceBindingsEqual(Map<String, Set<String>> expected, List<RestaurantMenuSources.Source> actual) {
        if (actual.size() != expected.size()) return false;
        int index = 0;
        for (Map.Entry<String, Set<String>> entry : expected.entrySet()) {
            RestaurantMenuSources.Source source = actual.get(index++);
            if (!entry.getKey().equals(source.url) || !List.copyOf(entry.getValue()).equals(source.menuNames)) return false;
        }
        return true;
    }

    private static boolean sourceActionMatches(View card, View footer, View action, String tag, String label, boolean expected) {
        return expected ? action instanceof TextView && action.getParent() == footer && action.isClickable() && action.isEnabled()
                && label.contentEquals(((TextView) action).getText()) && count(card, view -> tag.equals(view.getTag())) == 1
                : action == null;
    }

    private static int count(View root, Predicate<View> predicate) {
        if (root == null) return 0;
        int found = predicate.test(root) ? 1 : 0;
        if (root instanceof ViewGroup) for (int index = 0; index < ((ViewGroup) root).getChildCount(); index++)
            found += count(((ViewGroup) root).getChildAt(index), predicate);
        return found;
    }
    static String safeStatus(String value) {
        return value != null && List.of("CONSENT", "READY", "PERMISSION", "LOCATING", "SEARCHING", "DENIED", "LOCATION_OFF", "TIMEOUT", "STOPPED",
                "RESULTS", "ERROR", "UNAUTHORIZED", "DISABLED", "NOT_CONSENTED", "INSUFFICIENT_RECORDS", "UNAVAILABLE",
                "NO_ELIGIBLE_MENUS", "NO_USEFUL_SELECTION", "REVIEW_REQUIRED", "COMPARED").contains(value) ? value : "UNKNOWN";
    }

    static final class Identity {
        long memberId, refreshExpiresAt; String sessionKey; int mealGuidanceConsentVersion;
        boolean sameSession(Identity other) { return other != null && memberId == other.memberId && sessionKey.equals(other.sessionKey); }
    }
    static final class Snapshot {
        final String stage, guidanceStatus, menuStatus;
        final int restaurantCount, directionCount, selectionCount, publicFactsMenuCount, boundSelectionCount, inputMenuCount, comparedMenuCount;
        private final String expectedPlaceId;
        final boolean boundPlaceReturned, boundMenusArePublicFacts, sourceProseAbsent, selectedRefsValid, personalizedOrder, boundCardPersonalized;
        boolean boundCardSelected, publicFactsLabelVisible, menuNamesVisible, automaticPriorityVisible,
                automaticReasonVisible, automaticDetailsVisible, knownNutritionVisible, redundantPanelsAbsent,
                portionVisible, menuSourcesVisible, namesOnlyNoteCorrect, brandStandardLabelVisible,
                branchVariationNoticeVisible;
        final boolean brandStandardMenuPresent;
        Snapshot(NearbyRestaurantsActivity.NearbyState value, String expectedPlace) {
            expectedPlaceId = expectedPlace;
            stage = safeStatus(value.stage.name()); guidanceStatus = safeStatus(value.result.mealGuidance.status);
            menuStatus = safeStatus(value.result.menuPersonalization.status); restaurantCount = value.result.places.size();
            directionCount = value.result.mealGuidance.directions.size(); selectionCount = value.result.menuPersonalization.rankings.size();
            inputMenuCount = value.result.menuPersonalization.inputMenuCount; comparedMenuCount = value.result.menuPersonalization.comparedMenuCount;
            NearbyRestaurantsActivity.Place bound = null;
            for (NearbyRestaurantsActivity.Place place : value.result.places) if (expectedPlace.equals(place.placeId)) bound = place;
            boundPlaceReturned = bound != null;
            brandStandardMenuPresent = bound != null && bound.hasBrandStandardMenus();
            int facts = 0; boolean publicFacts = bound != null && !bound.menus.isEmpty(), proseAbsent = publicFacts;
            if (bound != null) for (NearbyRestaurantsActivity.Menu menu : bound.menus) {
                if (menu.publicFactsOnly()) facts++;
                publicFacts &= menu.publicFactsOnly() && !menu.developmentPreview && menu.eligibleComparisonRef();
                proseAbsent &= menu.reasons.isEmpty();
            }
            publicFactsMenuCount = facts; boundMenusArePublicFacts = publicFacts; sourceProseAbsent = proseAbsent;
            boolean refsValid = selectionCount > 0; int boundSelections = 0;
            for (NearbyRestaurantsActivity.MenuComparisonRanking ranking : value.result.menuPersonalization.rankings) {
                boolean found = false;
                for (NearbyRestaurantsActivity.Place place : value.result.places) for (NearbyRestaurantsActivity.Menu menu : place.menus)
                    if (menu.eligibleComparisonRef() && menu.comparisonRef.equals(ranking.comparisonRef)) found = true;
                if (bound != null) for (NearbyRestaurantsActivity.Menu menu : bound.menus)
                    if (menu.eligibleComparisonRef() && menu.comparisonRef.equals(ranking.comparisonRef)) boundSelections++;
                refsValid &= found && !ranking.reasons.isEmpty();
            }
            selectedRefsValid = refsValid; boundSelectionCount = boundSelections;
            personalizedOrder = "PERSONALIZED_MENU_CHOICES".equals(value.result.ranking);
            boundCardPersonalized = bound != null && "RECORD_MENU_GUIDANCE".equals(bound.recommendationBasis);
        }
        void observeCard(NearbyRestaurantsActivity activity, NearbyRestaurantsActivity.NearbyState value) {
            View root = activity.getWindow().getDecorView(), card = find(root, view -> "restaurant-swipe-card".equals(view.getTag()));
            boundCardSelected = value.selected != null && expectedPlaceId.equals(value.selected.placeId);
            if (card == null || !boundCardSelected) return;
            publicFactsLabelVisible = hasTag(card, "menu-public-facts");
            brandStandardLabelVisible = hasTag(card, "menu-brand-standard") && hasText(card, "브랜드 공식 표준 메뉴");
            branchVariationNoticeVisible = hasTag(card, "menu-brand-variation-note") && hasText(card, "지점 별로 메뉴가 상이할 수 있습니다.");
            automaticPriorityVisible = hasTag(card, "menu-personalization-priority");
            automaticReasonVisible = hasTag(card, "menu-personalization-reason");
            automaticDetailsVisible = hasTag(card, "menu-personalization-details");
            menuNamesVisible = !value.selected.menus.isEmpty(); knownNutritionVisible = portionVisible = namesOnlyNoteCorrect = true;
            menuSourcesVisible = consolidatedMenuSourcesMatch(card, value.selected.menus);
            for (NearbyRestaurantsActivity.Menu menu : value.selected.menus) {
                menuNamesVisible &= hasText(card, menu.name);
                View title = find(card, view -> view instanceof TextView && menu.name.contentEquals(((TextView) view).getText()));
                View menuCard = title != null && title.getParent() instanceof View ? (View) title.getParent() : null;
                if (menuCard == null) { knownNutritionVisible = portionVisible = menuSourcesVisible = namesOnlyNoteCorrect = false; continue; }
                portionVisible &= hasText(menuCard, "UNKNOWN".equals(menu.portionStatus) ? "분량 미공개" : menu.portion);
                if (menu.hasPublishedNutrition()) {
                    knownNutritionVisible &= hasText(menuCard, "열량 " + NearbyRestaurantsActivity.known(menu.calories, " kcal"));
                    knownNutritionVisible &= hasText(menuCard, "탄수화물 " + NearbyRestaurantsActivity.known(menu.carbohydrate, " g")
                            + " · 단백질 " + NearbyRestaurantsActivity.known(menu.protein, " g") + " · 지방 " + NearbyRestaurantsActivity.known(menu.fat, " g"));
                } else knownNutritionVisible &= hasTag(menuCard, "menu-nutrition-unpublished") && !hasText(menuCard, "열량 0 kcal");
                NearbyRestaurantsActivity.MenuComparisonRanking selection = value.result.menuPersonalization.forRef(menu.comparisonRef);
                if (selection != null && "MENU_NAME".equals(selection.comparisonBasis))
                    namesOnlyNoteCorrect &= hasTag(menuCard, "menu-personalization-details")
                            && selection.detailText().contains("메뉴명만 참고한 안내예요. 영양값과 분량을 비교한 결과는 아니에요.");
            }
            redundantPanelsAbsent = !hasTag(root, "restaurant-meal-guidance") && !hasTag(root, "restaurant-meal-guidance-summary")
                    && !hasText(card, "추천 이유 더 보기") && !hasText(card, "내 기록과 메뉴 비교");
        }
        JsonObject safeReport() {
            JsonObject data = new JsonObject(); data.addProperty("stage", stage); data.addProperty("guidanceStatus", guidanceStatus);
            data.addProperty("menuPersonalizationStatus", menuStatus); data.addProperty("restaurantCount", restaurantCount);
            data.addProperty("guidanceDirectionCount", directionCount); data.addProperty("selectedMenuCount", selectionCount);
            data.addProperty("inputMenuCount", inputMenuCount); data.addProperty("comparedMenuCount", comparedMenuCount);
            data.addProperty("boundSelectedMenuCount", boundSelectionCount);
            data.addProperty("publicFactsMenuCount", publicFactsMenuCount); data.addProperty("boundPlaceReturned", boundPlaceReturned);
            data.addProperty("boundMenusArePublicFacts", boundMenusArePublicFacts); data.addProperty("sourceProseAbsent", sourceProseAbsent);
            data.addProperty("selectedRefsValid", selectedRefsValid); data.addProperty("personalizedOrder", personalizedOrder);
            data.addProperty("boundCardPersonalized", boundCardPersonalized); data.addProperty("boundCardSelected", boundCardSelected);
            data.addProperty("publicFactsLabelVisible", publicFactsLabelVisible); data.addProperty("menuNamesVisible", menuNamesVisible);
            data.addProperty("automaticPriorityVisible", automaticPriorityVisible); data.addProperty("automaticReasonVisible", automaticReasonVisible);
            data.addProperty("automaticDetailsVisible", automaticDetailsVisible); data.addProperty("knownNutritionVisible", knownNutritionVisible);
            data.addProperty("portionVisible", portionVisible); data.addProperty("menuSourcesVisible", menuSourcesVisible);
            data.addProperty("namesOnlyNoteCorrect", namesOnlyNoteCorrect);
            data.addProperty("redundantPanelsAbsent", redundantPanelsAbsent);
            data.addProperty("brandStandardMenuPresent", brandStandardMenuPresent);
            data.addProperty("brandStandardLabelVisible", brandStandardLabelVisible);
            data.addProperty("branchVariationNoticeVisible", branchVariationNoticeVisible); return data;
        }
    }
}
