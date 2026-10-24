package com.daniel.health.morrow;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.SystemClock;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.daniel.health.morrow.data.RecordSaveEvent;
import com.daniel.health.morrow.remote.MissionCollectionMemoryGateway;
import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import java.net.InetAddress;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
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
import static org.junit.Assert.*;

/** Fresh-read/lifecycle checks against loopback only, using a disposable in-memory account. */
@RunWith(AndroidJUnit4.class)
public final class LiveRecordFeedbackStateTest {
    private static final LocalDate TODAY = LocalDate.of(2026, 10, 24);
    private MockWebServer server;
    private Fixture fixture;
    private MissionCollectionMemoryGateway memory;
    private MissionCollectionMemoryGateway replacement;
    private LiveState state;

    @Before public void createIsolatedState() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("com.daniel.health.morrow.e2e", context.getPackageName());
        assertEquals("http://10.0.2.2:18090/", BuildConfig.API_BASE_URL);
        assertFalse(BuildConfig.MAPS_CONFIGURED);
        assertFalse(BuildConfig.GOOGLE_LOGIN_CONFIGURED);
        assertEquals(PackageManager.PERMISSION_DENIED,
                context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION));
        assertEquals(PackageManager.PERMISSION_DENIED,
                context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION));
        fixture = new Fixture();
        server = new MockWebServer();
        server.setDispatcher(fixture);
        server.start(InetAddress.getByName("127.0.0.1"), 0);
        memory = new MissionCollectionMemoryGateway(baseUrl());
        main(() -> {
            state = new LiveState(() -> TODAY);
            state.init(memory.gateway);
            state.setVisible(true);
        });
    }

    @After public void discardIsolatedState() throws Exception {
        if (fixture != null) fixture.releaseAll();
        try {
            main(() -> {
                if (state != null) { state.setVisible(false); state.onCleared(); }
                if (memory != null) memory.discard();
                if (replacement != null) replacement.discard();
            });
            if (fixture != null) assertEquals("Feedback tests must not mutate records or generate missions",
                    0, fixture.fallback.recordWrites.get() + fixture.fallback.ensures.get()
                            + fixture.fallback.completes.get());
        } finally { if (server != null) server.shutdown(); }
    }

    @Test public void cachedValuesCannotReleaseAReceiptBeforeBothFreshReadsFinish() throws Exception {
        Batch batch = fixture.batch("fresh", true, true);
        RecordSaveEvent event = event(TODAY);
        main(() -> {
            state.todayRecord = marker("cached");
            state.dayRecord = state.todayRecord;
            state.progress = marker("cached");
            state.recordChanged(event);
            assertNull(state.takeRecordFeedback());
        });
        batch.awaitRequests();
        batch.progressRelease.countDown();
        await(() -> hasMarker(state.progress, "fresh"));
        main(() -> {
            assertTrue(hasMarker(state.todayRecord, "cached"));
            assertNull(state.takeRecordFeedback());
        });
        batch.dailyRelease.countDown();
        await(() -> hasMarker(state.todayRecord, "fresh"));
        main(() -> {
            assertSame(event, state.takeRecordFeedback());
            assertNull(state.takeRecordFeedback());
            assertEquals(TODAY, state.selected);
        });
    }

    @Test public void freshDailyAloneStillWaitsForFreshProgress() throws Exception {
        Batch batch = fixture.batch("daily-first", true, true);
        RecordSaveEvent event = event(TODAY);
        main(() -> state.recordChanged(event));
        batch.awaitRequests();
        batch.dailyRelease.countDown();
        await(() -> hasMarker(state.todayRecord, "daily-first"));
        main(() -> assertNull(state.takeRecordFeedback()));
        batch.progressRelease.countDown();
        await(() -> hasMarker(state.progress, "daily-first"));
        main(() -> { assertSame(event, state.takeRecordFeedback()); assertNull(state.takeRecordFeedback()); });
    }

    @Test public void aFailedFreshReadDefersFeedbackUntilAnExplicitSuccessfulRefresh() throws Exception {
        Batch failed = fixture.batch("failed", false, false);
        failed.progressFails = true;
        RecordSaveEvent event = event(TODAY);
        main(() -> state.recordChanged(event));
        failed.awaitRequests();
        await(() -> !state.loading && !state.error.isEmpty());
        main(() -> assertNull(state.takeRecordFeedback()));
        fixture.batch("recovered", false, false);
        main(state::reload);
        await(() -> hasMarker(state.todayRecord, "recovered") && hasMarker(state.progress, "recovered"));
        main(() -> { assertSame(event, state.takeRecordFeedback()); assertNull(state.takeRecordFeedback()); });
    }

    @Test public void returningFromAnEditorCanQueueWhileHiddenThenShowOnlyAfterResume() throws Exception {
        main(() -> state.setVisible(false));
        Batch batch = fixture.batch("editor-return", true, true);
        RecordSaveEvent event = event(TODAY);
        main(() -> state.recordChanged(event));
        batch.awaitRequests();
        batch.release();
        await(() -> hasMarker(state.todayRecord, "editor-return") && hasMarker(state.progress, "editor-return"));
        main(() -> {
            assertNull(state.takeRecordFeedback());
            state.setVisible(true);
            assertSame(event, state.takeRecordFeedback());
            assertNull(state.takeRecordFeedback());
        });
    }

    @Test public void hidingAfterTheSaveDiscardsDelayedFeedbackAndItDoesNotReplayOnResume() throws Exception {
        Batch batch = fixture.batch("hidden", true, true);
        main(() -> state.recordChanged(event(TODAY)));
        batch.awaitRequests();
        main(() -> state.setVisible(false));
        batch.release();
        await(() -> hasMarker(state.todayRecord, "hidden") && hasMarker(state.progress, "hidden"));
        main(() -> {
            assertNull(state.takeRecordFeedback());
            state.setVisible(true);
            assertNull(state.takeRecordFeedback());
        });
    }

    @Test public void sameMemberReloginInvalidatesTheOldEditorAndItsQueuedReceipt() throws Exception {
        Batch stale = fixture.batch("old-session", true, true);
        main(() -> {
            state.prepareRecordEditor();
            assertTrue(state.currentRecordEditor());
            state.recordChanged(event(TODAY));
        });
        stale.awaitRequests();
        replacement = new MissionCollectionMemoryGateway(baseUrl());
        main(() -> {
            memory.discard();
            state.init(replacement.gateway);
            assertFalse(state.currentRecordEditor());
            assertNull(state.takeRecordFeedback());
        });
        fixture.batch("new-session", false, false);
        main(state::reload);
        stale.release();
        await(() -> hasMarker(state.todayRecord, "new-session") && hasMarker(state.progress, "new-session"));
        main(() -> assertNull(state.takeRecordFeedback()));
    }

    @Test public void aSupersededPreSaveReadCannotUnlockOrReplaceThePostSaveGeneration() throws Exception {
        Batch before = fixture.batch("pre-save", true, true);
        main(state::reload);
        before.awaitRequests();
        Batch after = fixture.batch("post-save", true, true);
        RecordSaveEvent event = event(TODAY);
        main(() -> state.recordChanged(event));
        after.awaitRequests();
        before.release();
        main(() -> assertNull(state.takeRecordFeedback()));
        after.release();
        await(() -> hasMarker(state.todayRecord, "post-save") && hasMarker(state.progress, "post-save"));
        main(() -> {
            assertSame(event, state.takeRecordFeedback());
            assertNull(state.takeRecordFeedback());
            assertTrue(hasMarker(state.todayRecord, "post-save"));
            assertTrue(hasMarker(state.progress, "post-save"));
        });
    }

    @Test public void ordinaryReadsAndAnUncertainSaveDoNotInventSuccessFeedback() {
        fixture.batch("ordinary", false, false);
        main(state::reload);
        await(() -> !state.loading && state.todayRecord != null && state.progress != null);
        main(() -> assertNull(state.takeRecordFeedback()));
        fixture.batch("uncertain", false, false);
        main(() -> state.recordChanged(false));
        await(() -> hasMarker(state.todayRecord, "uncertain") && hasMarker(state.progress, "uncertain"));
        main(() -> { assertFalse(state.recordSaved); assertNull(state.takeRecordFeedback()); });
    }

    @Test public void aRapidAdditionalCreateKeepsThePendingFirstDailyReceiptButWaitsForTheNewestReads() throws Exception {
        Batch firstRead = fixture.batch("first-create", true, true);
        RecordSaveEvent first = event(TODAY);
        main(() -> state.recordChanged(first));
        firstRead.awaitRequests();
        JsonObject additionalFeedback = first.recordFeedback.deepCopy();
        additionalFeedback.addProperty("kind", "SAVED");
        RecordSaveEvent additional = RecordSaveEvent.confirmed("EXERCISE", "CREATED", TODAY, additionalFeedback);
        Batch newestRead = fixture.batch("additional-create", true, true);
        main(() -> state.recordChanged(additional));
        newestRead.awaitRequests();
        firstRead.release();
        main(() -> assertNull(state.takeRecordFeedback()));
        newestRead.progressRelease.countDown();
        await(() -> hasMarker(state.progress, "additional-create"));
        main(() -> assertNull(state.takeRecordFeedback()));
        newestRead.dailyRelease.countDown();
        await(() -> hasMarker(state.todayRecord, "additional-create"));
        main(() -> {
            assertSame("The first-day celebration must not be overwritten by the following quiet save",
                    first, state.takeRecordFeedback());
            assertNull(state.takeRecordFeedback());
        });
    }

    @Test public void uncertainOrDeletionReloadClearsAnOlderPendingSuccessReceipt() throws Exception {
        for (boolean savedConfirmed : new boolean[]{false, true}) {
            String marker = savedConfirmed ? "deletion" : "uncertain-after-save";
            Batch older = fixture.batch(marker + "-old", true, true);
            main(() -> state.recordChanged(event(TODAY)));
            older.awaitRequests();
            fixture.batch(marker + "-fresh", false, false);
            main(() -> {
                state.recordChanged(savedConfirmed);
                assertNull(state.takeRecordFeedback());
            });
            older.release();
            await(() -> hasMarker(state.todayRecord, marker + "-fresh")
                    && hasMarker(state.progress, marker + "-fresh") && !state.loading);
            main(() -> {
                assertNull("A boolean reload must not revive an earlier receipt", state.takeRecordFeedback());
                assertNull(state.takeRecordFeedback());
            });
        }
    }

    private String baseUrl() { return server.url("/").newBuilder().host("127.0.0.1").build().toString(); }

    private static RecordSaveEvent event(LocalDate day) {
        JsonObject feedback = new JsonObject();
        feedback.addProperty("kind", "FIRST_DAILY");
        feedback.addProperty("eventKey", "record-day:" + day);
        feedback.addProperty("recordDate", day.toString());
        feedback.addProperty("today", TODAY.toString());
        feedback.addProperty("currentStreak", 4);
        feedback.addProperty("firstEver", false);
        return RecordSaveEvent.confirmed("FOOD", "CREATED", day, feedback);
    }

    private static JsonObject marker(String value) {
        JsonObject object = new JsonObject();
        object.addProperty("testRead", value);
        return object;
    }

    private static boolean hasMarker(JsonObject value, String expected) {
        return value != null && value.has("testRead") && expected.equals(value.get("testRead").getAsString());
    }

    private static void await(BooleanSupplier condition) {
        long deadline = SystemClock.uptimeMillis() + 7_000L;
        while (SystemClock.uptimeMillis() < deadline) {
            boolean[] ready = {false};
            main(() -> ready[0] = condition.getAsBoolean());
            if (ready[0]) return;
            SystemClock.sleep(10);
        }
        fail("Synthetic record feedback state did not reach the expected fresh-read state");
    }

    private static void main(Runnable action) { InstrumentationRegistry.getInstrumentation().runOnMainSync(action); }

    private static final class Batch {
        final String marker;
        final CountDownLatch dailySeen = new CountDownLatch(1), progressSeen = new CountDownLatch(1);
        final CountDownLatch dailyRelease, progressRelease;
        volatile boolean progressFails;
        Batch(String marker, boolean holdDaily, boolean holdProgress) {
            this.marker = marker;
            dailyRelease = new CountDownLatch(holdDaily ? 1 : 0);
            progressRelease = new CountDownLatch(holdProgress ? 1 : 0);
        }
        void awaitRequests() throws InterruptedException {
            assertTrue("Synthetic daily GET should start", dailySeen.await(7, TimeUnit.SECONDS));
            assertTrue("Synthetic progress GET should start", progressSeen.await(7, TimeUnit.SECONDS));
        }
        void release() { dailyRelease.countDown(); progressRelease.countDown(); }
    }

    private static final class Fixture extends Dispatcher {
        final MissionCollectionFixture fallback = new MissionCollectionFixture();
        final AtomicReference<Batch> current = new AtomicReference<>();
        final List<Batch> batches = new ArrayList<>();
        Fixture() {
            fallback.day.set(TODAY);
            fallback.current.set(MissionCollectionFixture.collection(TODAY, 2, 2));
        }
        synchronized Batch batch(String marker, boolean holdDaily, boolean holdProgress) {
            Batch value = new Batch(marker, holdDaily, holdProgress);
            batches.add(value);
            current.set(value);
            return value;
        }
        synchronized void releaseAll() { for (Batch batch : batches) batch.release(); }
        @Override public MockResponse dispatch(RecordedRequest request) throws InterruptedException {
            String path = request.getPath().split("\\?")[0];
            Batch batch = current.get();
            if ("GET".equals(request.getMethod()) && batch != null && path.endsWith("/daily-records")) {
                batch.dailySeen.countDown();
                if (!batch.dailyRelease.await(12, TimeUnit.SECONDS)) return error();
                JsonObject daily = marker(batch.marker);
                daily.addProperty("date", TODAY.toString());
                daily.add("foods", new JsonArray());
                daily.add("exercises", new JsonArray());
                daily.add("weight", JsonNull.INSTANCE);
                daily.add("nutritionSummary", new JsonObject());
                daily.add("exerciseSummary", new JsonObject());
                return json(daily);
            }
            if ("GET".equals(request.getMethod()) && batch != null && path.endsWith("/gamification/progress")) {
                batch.progressSeen.countDown();
                if (!batch.progressRelease.await(12, TimeUnit.SECONDS) || batch.progressFails) return error();
                return json(marker(batch.marker));
            }
            return fallback.dispatch(request);
        }
        private static MockResponse json(JsonObject value) {
            return new MockResponse().setHeader("Content-Type", "application/json").setBody(value.toString());
        }
        private static MockResponse error() {
            return new MockResponse().setResponseCode(422).setHeader("Content-Type", "application/json")
                    .setBody("{\"message\":\"합성 검사 읽기 오류\"}");
        }
    }
}
