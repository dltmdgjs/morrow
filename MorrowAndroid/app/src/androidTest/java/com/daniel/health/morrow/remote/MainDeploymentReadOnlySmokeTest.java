package com.daniel.health.morrow.remote;

import static org.junit.Assert.*;
import static org.junit.Assume.assumeTrue;

import android.app.Activity;
import android.content.Context;
import android.os.SystemClock;
import android.view.View;
import android.widget.TextView;
import androidx.lifecycle.ViewModelProvider;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;
import com.daniel.health.morrow.BuildConfig;
import com.daniel.health.morrow.LiveActivity;
import com.daniel.health.morrow.LiveState;
import com.daniel.health.morrow.RecordActivity;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * Explicit opt-in after consent for normal app startup (including automatic missions).
 * Uses the installed development account only for GETs and opening/cancelling existing UI.
 * Never signs in/out, replaces a gateway, edits a record, sends a chat, or changes consent.
 * No token, member ID, profile, or record body is exported; the local report has digests only.
 */
@RunWith(AndroidJUnit4.class)
public final class MainDeploymentReadOnlySmokeTest {
    private final LocalDate today = LocalDate.now(ZoneId.of("Asia/Seoul"));
    private final LocalDate start = LocalDate.of(1900, 1, 1);
    private HealthGateway api;
    private LiveActivity home;

    @Test public void installedMainReadsExistingRecordsAndOpensCoreScreensWithoutChangingThem() throws Exception {
        assumeTrue("Requires explicit consent for normal app startup and its mission generation",
                "true".equals(InstrumentationRegistry.getArguments().getString("mainDeploymentSmoke")));
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("com.daniel.health.morrow", context.getPackageName());
        assertTrue(BuildConfig.DEBUG);
        assertEquals("http://10.0.2.2:8080/", BuildConfig.API_BASE_URL);
        api = HealthGateway.get(context);
        assertTrue("The existing account must already be signed in by its owner", api.hasSession());
        long owner = api.memberId();
        boolean[] consent = decisions();
        JsonObject before = snapshot();
        JsonObject report = new JsonObject();
        report.addProperty("readOnlyHealthChecks", true);
        report.addProperty("rangeStart", start.toString());
        report.addProperty("rangeEnd", today.toString());
        report.addProperty("beforeHealthDigest", digest(before));
        try (ActivityScenario<LiveActivity> scenario = ActivityScenario.launch(LiveActivity.class)) {
            scenario.onActivity(activity -> home = activity);
            await(() -> onMain(() -> home != null && !state().loading && state().dayRecord != null), "Home data did not load");
            main(() -> {
                assertTrue("Home must not contain a server error", state().error.isEmpty());
                required(home, "home-record-calendar"); required(home, "home-intake-card");
            });
            report.addProperty("homeLoaded", true);

            LocalDate historical = recordedDate(before);
            if (historical != null) {
                main(() -> state().select(historical));
                await(() -> onMain(() -> !state().loading && state().dayRecord != null
                        && historical.toString().equals(state().dayRecord.get("date").getAsString())), "Historical records did not load");
                report.addProperty("historicalDateLoaded", true);
            }
            main(() -> state().select(today));
            await(() -> onMain(() -> !state().loading && state().selected.equals(today)
                    && state().dayRecord != null && today.toString().equals(state().dayRecord.get("date").getAsString())), "Returning to today did not load");
            for (String type : new String[]{"food", "exercise", "weight"}) {
                main(() -> assertTrue(required(home, "home-record-" + type).performClick()));
                await(() -> onMain(() -> resumed() instanceof RecordActivity), "Record popup did not open");
                main(() -> {
                    Activity popup = resumed(); required(popup, "record-popup-surface");
                    TextView date = (TextView) required(popup, "record-date-context");
                    assertTrue("Popup must use the selected home date", today.toString().equals(date.getText().toString()));
                    assertFalse("Popup date is context, not another date selector", date.isClickable());
                    assertTrue(required(popup, "record-back").performClick());
                });
                await(() -> onMain(() -> resumed() == home), "Cancelling a popup did not return to the same home");
            }
            report.addProperty("threePopupsOpenedAndCancelled", true);

            main(() -> assertTrue(required(home, "nav-statistics").performClick()));
            await(() -> onMain(() -> state().tab == 1 && state().statistics != null), "Statistics did not load");
            main(() -> { required(home, "statistics-page"); assertTrue(state().error.isEmpty()); });
            report.addProperty("statisticsLoaded", true);

            main(() -> assertTrue(required(home, "nav-community").performClick()));
            await(() -> onMain(() -> home.findViewById(android.R.id.content).findViewWithTag("community-feed-toolbar") != null
                    && home.findViewById(android.R.id.content).findViewWithTag("community-feed-loading") == null), "Community feed did not load");
            main(() -> { required(home, "community-compose"); required(home, "community-manage"); });
            main(() -> assertNull("Community feed must not show a server error",
                    home.findViewById(android.R.id.content).findViewWithTag("community-feed-error")));
            report.addProperty("feedToolbarLoaded", true);

            main(() -> assertTrue(required(home, "nav-coach").performClick()));
            await(() -> onMain(() -> state().tab == 2 && home.findViewById(android.R.id.content).findViewWithTag("coach-home") != null), "Coach home did not load");
            main(() -> { required(home, "coach-chat-list-button"); required(home, "coach-record-analysis-button"); });
            report.addProperty("coachLoaded", true);
            main(() -> assertTrue(required(home, "nav-today").performClick()));
            await(() -> onMain(() -> !state().loading && state().tab == 0), "Home did not resume");

            JsonObject after = snapshot();
            assertTrue("The existing account must remain the same", api.hasSession() && api.memberId() == owner);
            assertTrue("Existing profile and health records must remain unchanged", before.equals(after));
            boolean[] next = decisions();
            assertArrayEquals("Optional consent choices must remain unchanged", consent, next);
            report.addProperty("afterHealthDigest", digest(after));
            report.addProperty("sameAccount", true);
            report.addProperty("healthRecordsUnchanged", true);
            report.addProperty("consentDecisionsUnchanged", true);
            report.addProperty("passed", true);
        } finally {
            try (FileOutputStream output = new FileOutputStream(new File(context.getCacheDir(), "main-deployment-readonly-report.json"))) {
                output.write(report.toString().getBytes(StandardCharsets.UTF_8));
            }
        }
    }

    private JsonObject snapshot() throws Exception {
        JsonObject result = new JsonObject();
        result.add("member", request(api::member));
        result.add("foods", MainDeploymentReadOnlySmokeTest.<JsonArray>request(callback -> api.foods(start, today, callback)));
        result.add("exercises", MainDeploymentReadOnlySmokeTest.<JsonArray>request(callback -> api.exercises(start, today, callback)));
        result.add("weights", MainDeploymentReadOnlySmokeTest.<JsonArray>request(callback -> api.weights(start, today, callback)));
        return result;
    }
    private boolean[] decisions() {
        return new boolean[]{api.hasMealGuidanceConsent(), api.hasMealGuidanceDecision(),
                api.hasMenuComparisonConsent(), api.hasMenuComparisonDecision(), api.hasFoodPhotoConsent()};
    }
    private LocalDate recordedDate(JsonObject snapshot) {
        for (String key : new String[]{"foods", "exercises", "weights"})
            for (JsonElement row : snapshot.getAsJsonArray(key)) {
                LocalDate date = LocalDate.parse(row.getAsJsonObject().get("date").getAsString());
                if (date.isBefore(today)) return date;
            }
        return null;
    }
    private LiveState state() { return new ViewModelProvider(home).get(LiveState.class); }
    private static View required(Activity activity, String tag) {
        View result = activity.findViewById(android.R.id.content).findViewWithTag(tag);
        assertNotNull("Required UI: " + tag, result); return result;
    }
    private static Activity resumed() {
        for (Activity activity : ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)) return activity;
        return null;
    }
    private static boolean onMain(BooleanSupplier condition) {
        AtomicBoolean result = new AtomicBoolean(); main(() -> result.set(condition.getAsBoolean())); return result.get();
    }
    private static void main(Runnable action) { InstrumentationRegistry.getInstrumentation().runOnMainSync(action); }
    private static void await(BooleanSupplier condition, String failure) {
        long until = SystemClock.uptimeMillis() + 45000;
        while (SystemClock.uptimeMillis() < until) {
            if (condition.getAsBoolean()) { InstrumentationRegistry.getInstrumentation().waitForIdleSync(); return; }
            SystemClock.sleep(100);
        }
        fail(failure);
    }
    private interface Operation<T> { void start(HealthGateway.Callback<T> callback); }
    private static <T> T request(Operation<T> operation) throws Exception {
        CountDownLatch done = new CountDownLatch(1); AtomicReference<T> result = new AtomicReference<>();
        AtomicReference<ApiError> error = new AtomicReference<>();
        operation.start(new HealthGateway.Callback<T>() {
            @Override public void onSuccess(T value) { result.set(value); done.countDown(); }
            @Override public void onError(ApiError value) { error.set(value); done.countDown(); }
        });
        assertTrue("Read-only request timed out", done.await(45, TimeUnit.SECONDS));
        assertTrue("Read-only request failed (response body deliberately omitted)", error.get() == null);
        return result.get();
    }
    private static String digest(JsonObject value) throws Exception {
        byte[] bytes = MessageDigest.getInstance("SHA-256").digest(value.toString().getBytes(StandardCharsets.UTF_8));
        StringBuilder output = new StringBuilder(); for (byte b : bytes) output.append(String.format(java.util.Locale.ROOT, "%02x", b & 255)); return output.toString();
    }
}
