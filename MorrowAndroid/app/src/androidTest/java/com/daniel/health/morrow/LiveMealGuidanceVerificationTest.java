package com.daniel.health.morrow;

import android.Manifest;
import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Base64;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.inspector.WindowInspector;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.lifecycle.ViewModelProvider;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.lifecycle.ActivityLifecycleCallback;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;
import com.daniel.health.morrow.data.NearbyLocationConsent;
import com.daniel.health.morrow.data.NearbySearchRadius;
import com.daniel.health.morrow.remote.HealthGateway;
import com.daniel.health.morrow.remote.ApiError;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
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
 * Explicit opt-in real nearby journey. Existing authenticated debug app only; no fixtures,
 * login/logout, global gateway replacement, health writes or Main/Live navigation. Human approval
 * for the limited health-summary OpenAI transmission AND current location/Google is required
 * before passing verifyLiveMealGuidance=true. There are at most three search actions: initial,
 * radius change, refresh. Token rotation through the existing app transport is permitted.
 * Reports contain only counts/statuses/search radius/direction IDs. Actual widget captures stay app-private.
 */
@RunWith(AndroidJUnit4.class)
public final class LiveMealGuidanceVerificationTest {
    public static final String REPORT = "live-meal-guidance-verification.json";
    private static final long WAIT_MS = 60_000;
    private final JsonObject report = new JsonObject();
    private final JsonArray searches = new JsonArray();
    private Context context;
    private HealthGateway api;
    private ActivityScenario<NearbyRestaurantsActivity> host;
    private String checkpoint = "PRECONDITIONS";
    private Snapshot last;

    @Test public void existingAccountGetsRealGuidanceAndKeepsItThroughSwipeRadiusAndRefresh() throws Exception {
        Assume.assumeTrue("Real nearby verification requires explicit human-approved opt-in",
                "true".equalsIgnoreCase(InstrumentationRegistry.getArguments().getString("verifyLiveMealGuidance", "false")));
        Instrumentation instrument = InstrumentationRegistry.getInstrumentation();
        context = instrument.getTargetContext();
        assertEquals("Only the existing normal development app is allowed", "com.daniel.health.morrow", context.getPackageName());
        assertTrue("Normal debug is required", BuildConfig.DEBUG);
        assertTrue("Meal-guidance rollout must be explicitly enabled", BuildConfig.MEAL_GUIDANCE_ENABLED);
        assertTrue("Configured real Google Maps is required", BuildConfig.MAPS_CONFIGURED);
        assertEquals("Only the existing local development API is in scope", "http://10.0.2.2:8080/", BuildConfig.API_BASE_URL);
        assertTrue("Existing location agreement is required", new NearbyLocationConsent(context).isGranted());
        assertTrue("Existing foreground location permission is required",
                context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
                        || context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED);
        // Reject an invalid/expired envelope before production recovery can create/erase a key.
        Identity before = readOnlyIdentity();
        assertTrue("A previously declined purpose must be re-enabled explicitly before this journey", before.mealGuidanceConsentVersion >= 0);
        api = HealthGateway.get(context);
        assertTrue("The existing authenticated account is required; this test never signs in", api.hasSession());
        assertTrue("The existing account must remain the same", before.memberId == api.memberId());
        final BooleanSupplier session = api.sessionValidity();
        final boolean manualConsent = api.hasMenuComparisonConsent();
        AtomicBoolean unrelatedActivity = new AtomicBoolean();
        ActivityLifecycleCallback observer = (activity, stage) -> {
            if ((stage == Stage.CREATED || stage == Stage.STARTED || stage == Stage.RESUMED)
                    && (activity instanceof MainActivity || activity instanceof LiveActivity
                    || activity instanceof WelcomeActivity || activity instanceof AuthActivity)) unrelatedActivity.set(true);
        };
        ActivityLifecycleMonitorRegistry.getInstance().addLifecycleCallback(observer);
        report.addProperty("mode", "HUMAN_APPROVED_LIVE_NEARBY_ONLY");
        report.addProperty("healthRecordWritesIssuedByTest", 0);
        report.addProperty("loginLogoutRequestsIssuedByTest", 0);
        report.add("searches", searches);
        report.addProperty("consentVersionBefore", before.mealGuidanceConsentVersion);
        final String recordFingerprint = recordFingerprint();
        boolean passed = false;
        try {
            // Clear only navigation history, never application data. Closing this task must not
            // resume a previous Live/Main screen that could generate unrelated daily missions.
            Intent direct = new Intent(context, NearbyRestaurantsActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
            host = ActivityScenario.launch(direct);
            checkpoint = "PURPOSE_CONSENT";
            if (!api.hasMealGuidanceConsent()) {
                await(() -> clickVisibleConsent(), 10_000, "The separate purpose-consent UI did not appear");
                assertTrue("The actual app UI must persist separate consent", api.hasMealGuidanceConsent());
            }
            report.addProperty("separateGuidanceConsentGranted", api.hasMealGuidanceConsent());
            report.addProperty("consentVersionAfter", readOnlyIdentity().mealGuidanceConsentVersion);
            assertTrue("Manual menu-comparison permission must not be inherited or changed", manualConsent == api.hasMenuComparisonConsent());
            checkpoint = "FIRST_GUIDANCE";
            Snapshot first = awaitResult(0);
            searches.add(first.safeReport("INITIAL"));
            assertCompactResultSurface();
            capture("restaurant-map-section", "live-meal-guidance-ready.png");
            requireReady(first);
            if (first.relatedCount > 0) selectRelatedCardAndCapture();
            else capture("restaurant-swipe-card", "live-meal-guidance-card.png");
            checkpoint = "CARD_SWIPE";
            if (first.restaurantCount > 1) {
                int oldIndex = selectedIndex();
                swipeOneCard(oldIndex + 1 < first.restaurantCount);
                await(() -> selectedIndex() != oldIndex, 5_000, "Physical card swipe did not change the selected restaurant");
                report.addProperty("cardSwipeGestureVerified", true);
            } else report.addProperty("physicalSwipeNotApplicableSingleResult", true);
            checkpoint = "RADIUS_CHANGE";
            int revision = first.revision;
            final int targetRadius = first.radiusMeters == 3000 ? 1500 : 3000;
            host.onActivity(activity -> {
                View slider = find(activity.getWindow().getDecorView(), view -> "검색 반경 선택".equals(view.getContentDescription()));
                assertNotNull("The actual radius bar must exist", slider);
                Bundle value = new Bundle();
                value.putFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, NearbySearchRadius.indexOf(targetRadius));
                assertTrue("The accessible radius bar must accept a real UI action",
                        slider.performAccessibilityAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.getId(), value));
            });
            Snapshot widened = awaitResult(revision);
            searches.add(widened.safeReport("RADIUS_CHANGE"));
            requireReady(widened);
            assertCompactResultSurface();
            assertEquals("The selected radius must reach the real request", targetRadius, widened.radiusMeters);
            assertEquals("Radius changes must reuse the same guidance snapshot", first.directionIds, widened.directionIds);
            checkpoint = "REFRESH";
            host.onActivity(activity -> {
                View refresh = find(activity.getWindow().getDecorView(), view -> "현재 위치로 다시 찾기".equals(view.getContentDescription()));
                assertNotNull("The actual refresh icon must exist", refresh);
                assertTrue("Refresh must use its normal UI handler", refresh.performClick());
            });
            Snapshot refreshed = awaitResult(widened.revision);
            searches.add(refreshed.safeReport("REFRESH"));
            requireReady(refreshed);
            assertCompactResultSurface();
            assertEquals("Refresh must keep the chosen radius", targetRadius, refreshed.radiusMeters);
            assertEquals("Refresh alone must reuse the same guidance snapshot", first.directionIds, refreshed.directionIds);
            checkpoint = "FINAL_SESSION";
            assertTrue("Account/session identity must remain valid across token rotation", session.getAsBoolean());
            assertTrue("The existing encrypted account/session identity must remain unchanged", before.sameSession(readOnlyIdentity()));
            assertTrue("Location agreement must remain unchanged", new NearbyLocationConsent(context).isGranted());
            assertTrue("No unrelated screen may start daily missions or other AI work", !unrelatedActivity.get());
            report.addProperty("sameAccountAndSession", true);
            report.addProperty("locationConsentPreserved", true);
            report.addProperty("manualMenuComparisonConsentPreserved", manualConsent == api.hasMenuComparisonConsent());
            report.addProperty("unrelatedMainOrLiveOpened", false);
            assertEquals("Existing food/exercise/weight records must not change", recordFingerprint, recordFingerprint());
            report.addProperty("recentHealthRecordsUnchanged", true);
            passed = true;
        } finally {
            // Provider failures must not skip preservation checks. Never export identities,
            // tokens, records or their fingerprints; report only the comparison results.
            try {
                report.addProperty("sameAccountAndSession", session.getAsBoolean() && before.sameSession(readOnlyIdentity()));
                report.addProperty("locationConsentPreserved", new NearbyLocationConsent(context).isGranted());
                report.addProperty("manualMenuComparisonConsentPreserved", manualConsent == api.hasMenuComparisonConsent());
                report.addProperty("recentHealthRecordsUnchanged", recordFingerprint.equals(recordFingerprint()));
                report.addProperty("preservationChecksCompleted", true);
            } catch (Exception unavailable) {
                report.addProperty("preservationChecksCompleted", false);
            }
            report.addProperty("passed", passed);
            report.addProperty("lastCheckpoint", checkpoint);
            report.addProperty("unrelatedMainOrLiveOpened", unrelatedActivity.get());
            if (last != null) report.add("lastResult", last.safeReport("LAST_OBSERVED"));
            if (!passed && host != null) capture("restaurant-map-section", "live-meal-guidance-current.png");
            writeReport();
            ActivityLifecycleMonitorRegistry.getInstance().removeLifecycleCallback(observer);
            // Never explicitly navigate to home/coach. Instrumentation teardown may return to
            // the launcher; the real agreement, session, records and private evidence remain.
        }
    }

    private boolean clickVisibleConsent() {
        AtomicBoolean clicked = new AtomicBoolean();
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            if (Build.VERSION.SDK_INT < 29) return;
            for (View root : WindowInspector.getGlobalWindowViews()) {
                // This opt-in test authorizes automatic guidance only. Never decide an
                // additional, previously unasked manual-comparison purpose on the user's behalf.
                View manual = find(root, view -> "dining-consent-manual".equals(view.getTag()) && view.isShown());
                if (manual != null) return;
                View guidance = find(root, view -> "dining-consent-guidance".equals(view.getTag()) && view.isShown());
                View button = find(root, view -> "dining-consent-save".equals(view.getTag()) && view.isShown() && view.isClickable());
                if (guidance != null && button != null) {
                    if (!guidance.isSelected() && !guidance.performClick()) return;
                    clicked.set(button.performClick()); return;
                }
            }
        });
        return clicked.get();
    }

    private Snapshot awaitResult(int afterRevision) {
        long until = SystemClock.uptimeMillis() + WAIT_MS;
        do {
            AtomicReference<Snapshot> observed = new AtomicReference<>();
            host.onActivity(activity -> observed.set(new Snapshot(state(activity))));
            last = observed.get();
            if (last.revision > afterRevision && "RESULTS".equals(last.stage)) return last;
            if ("ERROR".equals(last.stage) || "UNAUTHORIZED".equals(last.stage)
                    || "TIMEOUT".equals(last.stage) || "LOCATION_OFF".equals(last.stage) || "DENIED".equals(last.stage))
                throw new AssertionError("Nearby verification stopped with stage " + last.stage);
            SystemClock.sleep(250);
        } while (SystemClock.uptimeMillis() < until);
        throw new AssertionError("Nearby verification did not complete within its bounded wait");
    }

    private static void requireReady(Snapshot value) {
        assertTrue("Meal guidance status: " + value.guidanceStatus, "READY".equals(value.guidanceStatus));
        assertTrue("The real provider must return at least one restaurant", value.restaurantCount > 0);
        assertTrue("Guidance needs one or two closed directions", !value.directionIds.isEmpty() && value.directionIds.size() <= 2);
        assertTrue("Every related restaurant must have a factual reason and conditional ordering tip", value.relatedComplete);
    }

    private void assertCompactResultSurface() {
        host.onActivity(activity -> {
            View root = activity.getWindow().getDecorView();
            assertNotNull("The unified map surface must remain", find(root, view -> "restaurant-map-section".equals(view.getTag())));
            assertNotNull("The unified card surface must remain", find(root, view -> "restaurant-swipe-card".equals(view.getTag())));
            assertNull("The removed guidance panel must not return", find(root, view -> "restaurant-meal-guidance".equals(view.getTag())));
            assertNull("The removed guidance summary must not return", find(root, view -> "restaurant-meal-guidance-summary".equals(view.getTag())));
            assertNull("Restaurant-level details must not duplicate menu details", find(root, view -> view instanceof TextView
                    && "추천 이유 더 보기".contentEquals(((TextView) view).getText())));
        });
        report.addProperty("redundantGuidancePanelsAbsent", true);
    }

    private void selectRelatedCardAndCapture() throws Exception {
        final int[] target = {0};
        host.onActivity(activity -> {
            NearbyRestaurantsActivity.NearbyState value = state(activity);
            while (target[0] < value.result.places.size() && !"TYPE_GUIDANCE".equals(value.result.places.get(target[0]).recommendationBasis)) target[0]++;
        });
        while (selectedIndex() < target[0]) {
            int before = selectedIndex();
            host.onActivity(activity -> {
                View deck = find(activity.getWindow().getDecorView(), view -> "restaurant-swipe-deck".equals(view.getTag()));
                assertNotNull("The unified live card deck must exist", deck);
                assertTrue("Related card must be reachable through UI", deck.performAccessibilityAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD, null));
            });
            await(() -> selectedIndex() > before, 5_000, "Related card navigation did not settle");
        }
        capture("restaurant-swipe-card", "live-meal-guidance-card.png");
    }

    private int selectedIndex() {
        final int[] index = {-1}; host.onActivity(activity -> index[0] = state(activity).selectedIndex()); return index[0];
    }

    private void swipeOneCard(boolean forward) {
        AtomicReference<Rect> target = new AtomicReference<>();
        host.onActivity(activity -> {
            View root = activity.getWindow().getDecorView();
            View deck = find(root, view -> "restaurant-swipe-deck".equals(view.getTag()));
            ScrollView scroll = (ScrollView) find(root, view -> view instanceof ScrollView);
            assertNotNull("The actual live swipe deck must exist", deck); assertNotNull(scroll);
            int[] place = new int[2], viewport = new int[2]; deck.getLocationOnScreen(place); scroll.getLocationOnScreen(viewport);
            scroll.scrollBy(0, place[1] - viewport[1]);
        });
        InstrumentationRegistry.getInstrumentation().waitForIdleSync(); SystemClock.sleep(300);
        host.onActivity(activity -> {
            View root = activity.getWindow().getDecorView();
            View deck = find(root, view -> "restaurant-swipe-deck".equals(view.getTag()));
            Rect area = new Rect(); assertTrue("A physically visible card is required", deck.getGlobalVisibleRect(area));
            Rect window = new Rect(); deck.getWindowVisibleDisplayFrame(window); assertTrue(area.intersect(window));
            // The fixed attribution footer is not part of the gesture target.
            area.bottom = Math.min(area.bottom, area.top + Math.round(activity.getResources().getDisplayMetrics().density * 160));
            assertTrue("Card swipe requires unobscured visible space", area.width() > 80 && area.height() > 40);
            target.set(area);
        });
        Rect area = target.get(); float start = area.left + area.width() * (forward ? .82f : .18f);
        float end = area.left + area.width() * (forward ? .18f : .82f); float y = area.exactCenterY();
        long down = SystemClock.uptimeMillis();
        for (int step = 0; step <= 12; step++) {
            int action = step == 0 ? MotionEvent.ACTION_DOWN : step == 12 ? MotionEvent.ACTION_UP : MotionEvent.ACTION_MOVE;
            final int current = step;
            // Dispatch the touch gesture to the actual app deck. Global targeted injection can
            // hit Google renderer/overlay windows on recent emulator builds with another UID.
            // This tests the deck's real gesture handling, not a physical system-level swipe.
            host.onActivity(activity -> {
                View deck = find(activity.getWindow().getDecorView(), view -> "restaurant-swipe-deck".equals(view.getTag()));
                int[] offset = new int[2]; deck.getLocationOnScreen(offset);
                MotionEvent event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action,
                        start + (end - start) * current / 12f - offset[0], y - offset[1], 0);
                event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
                try { deck.dispatchTouchEvent(event); } finally { event.recycle(); }
            });
            SystemClock.sleep(30);
        }
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
    }

    private void capture(String tag, String name) throws Exception {
        if (host == null) return;
        host.onActivity(activity -> {
            View widget = find(activity.getWindow().getDecorView(), view -> tag.equals(view.getTag()));
            if (widget == null || widget.getWidth() <= 0 || widget.getHeight() <= 0) return;
            Bitmap picture = Bitmap.createBitmap(widget.getWidth(), Math.min(widget.getHeight(), 4096), Bitmap.Config.ARGB_8888);
            try {
                widget.draw(new Canvas(picture));
                try (FileOutputStream output = new FileOutputStream(new File(context.getFilesDir(), name))) {
                    assertTrue("Private widget capture must save", picture.compress(Bitmap.CompressFormat.PNG, 100, output));
                }
            } catch (Exception unavailable) { throw new AssertionError("Private widget capture failed"); }
            finally { picture.recycle(); }
        });
    }

    private Identity readOnlyIdentity() {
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
            Identity value = new Gson().fromJson(new String(plaintext, StandardCharsets.UTF_8), Identity.class);
            if (value == null || value.memberId <= 0 || value.sessionKey == null || value.refreshExpiresAt <= System.currentTimeMillis())
                throw new IllegalStateException();
            return value;
        } catch (Exception invalid) { throw new AssertionError("Existing secure session is unavailable; this verifier did not change it"); }
        finally { if (plaintext != null) Arrays.fill(plaintext, (byte) 0); }
    }

    /** Read-only 7-day record comparison. No names, IDs, values or fingerprints are exported. */
    private String recordFingerprint() throws Exception {
        java.time.LocalDate end = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Seoul"));
        java.time.LocalDate start = end.minusDays(6);
        StringBuilder observed = new StringBuilder();
        for (int kind = 0; kind < 3; kind++) {
            AtomicReference<JsonArray> value = new AtomicReference<>();
            AtomicBoolean failed = new AtomicBoolean();
            HealthGateway.Callback<JsonArray> callback = new HealthGateway.Callback<JsonArray>() {
                @Override public void onSuccess(JsonArray data) { value.set(data); }
                @Override public void onError(ApiError error) { failed.set(true); }
            };
            if (kind == 0) api.foods(start,end,callback);
            else if (kind == 1) api.exercises(start,end,callback);
            else api.weights(start,end,callback);
            await(() -> value.get() != null || failed.get(), 15_000, "Read-only record verification timed out");
            assertFalse("Read-only record verification failed", failed.get());
            observed.append(value.get().toString());
        }
        return java.util.Arrays.toString(java.security.MessageDigest.getInstance("SHA-256")
                .digest(observed.toString().getBytes(StandardCharsets.UTF_8)));
    }

    private void writeReport() throws Exception {
        try (FileOutputStream output = new FileOutputStream(new File(context.getFilesDir(), REPORT))) {
            output.write(new GsonBuilder().setPrettyPrinting().create().toJson(report).getBytes(StandardCharsets.UTF_8));
        }
    }
    private static void await(BooleanSupplier ready, long duration, String safeFailure) {
        long until = SystemClock.uptimeMillis() + duration;
        do { if (ready.getAsBoolean()) return; SystemClock.sleep(100); } while (SystemClock.uptimeMillis() < until);
        throw new AssertionError(safeFailure);
    }
    private static NearbyRestaurantsActivity.NearbyState state(NearbyRestaurantsActivity activity) {
        return new ViewModelProvider(activity).get(NearbyRestaurantsActivity.NearbyState.class);
    }
    private static View find(View root, Predicate<View> predicate) {
        ArrayDeque<View> pending = new ArrayDeque<>(); pending.add(root);
        while (!pending.isEmpty()) {
            View view = pending.removeFirst(); if (predicate.test(view)) return view;
            if (view instanceof ViewGroup) for (int index = 0; index < ((ViewGroup) view).getChildCount(); index++) pending.add(((ViewGroup) view).getChildAt(index));
        }
        return null;
    }
    private static final class Identity {
        long memberId, refreshExpiresAt; String sessionKey; int mealGuidanceConsentVersion;
        boolean sameSession(Identity other) { return other != null && memberId == other.memberId && sessionKey.equals(other.sessionKey); }
    }
    private static final class Snapshot {
        final String stage, guidanceStatus, ranking, menuStatus;
        final int revision, radiusMeters, restaurantCount, relatedCount, tipCount, publicFactsMenuCount;
        final boolean relatedComplete;
        final List<String> directionIds = new ArrayList<>();
        Snapshot(NearbyRestaurantsActivity.NearbyState value) {
            stage = value.stage.name(); revision = value.revision; radiusMeters = value.requestRadiusMeters;
            String status = value.result.mealGuidance.status;
            guidanceStatus = List.of("READY", "DISABLED", "NOT_CONSENTED", "INSUFFICIENT_RECORDS", "UNAVAILABLE").contains(status) ? status : "UNKNOWN";
            ranking = value.result.ranking.matches("[A-Z_]{1,48}") ? value.result.ranking : "UNKNOWN";
            menuStatus = value.result.menuPersonalization.status.matches("[A-Z_]{1,48}") ? value.result.menuPersonalization.status : "UNKNOWN";
            restaurantCount = value.result.places.size();
            for (NearbyRestaurantsActivity.MealDirection direction : value.result.mealGuidance.directions) directionIds.add(direction.id);
            int related = 0, tips = 0; boolean complete = true;
            for (NearbyRestaurantsActivity.Place place : value.result.places) if ("TYPE_GUIDANCE".equals(place.recommendationBasis)) {
                related++; tips += place.orderingTips.size(); complete &= !place.orderingTips.isEmpty() && !place.recommendationReasons.isEmpty();
            }
            relatedCount = related; tipCount = tips; relatedComplete = complete;
            int facts = 0;
            for (NearbyRestaurantsActivity.Place place : value.result.places)
                for (NearbyRestaurantsActivity.Menu menu : place.menus) if (menu.publicFactsOnly()) facts++;
            publicFactsMenuCount = facts;
        }
        JsonObject safeReport(String action) {
            JsonObject result = new JsonObject(); result.addProperty("action", action); result.addProperty("stage", stage);
            result.addProperty("guidanceStatus", guidanceStatus); result.addProperty("ranking", ranking);
            result.addProperty("menuPersonalizationStatus", menuStatus);
            result.addProperty("publicFactsMenuCount", publicFactsMenuCount);
            result.addProperty("radiusMeters", radiusMeters);
            result.addProperty("restaurantCount", restaurantCount); result.addProperty("relatedTypeCount", relatedCount); result.addProperty("orderingTipCount", tipCount);
            JsonArray ids = new JsonArray(); for (String id : directionIds) ids.add(id); result.add("directionIds", ids); return result;
        }
    }
}
