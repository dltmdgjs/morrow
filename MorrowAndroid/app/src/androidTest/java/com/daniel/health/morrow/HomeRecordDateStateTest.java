package com.daniel.health.morrow;

import android.content.Context;
import android.os.SystemClock;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.daniel.health.morrow.data.RecordSaveEvent;
import com.daniel.health.morrow.remote.MissionCollectionMemoryGateway;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.net.InetAddress;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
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

/** Date navigation only: disposable memory identity and loopback HTTP, never stored user data. */
@RunWith(AndroidJUnit4.class)
public final class HomeRecordDateStateTest {
    private static final LocalDate TODAY = LocalDate.of(2026, 10, 24);
    private final AtomicReference<LocalDate> clock = new AtomicReference<>(TODAY);
    private Fixture fixture;
    private MockWebServer server;
    private MissionCollectionMemoryGateway memory;
    private LiveState state;

    @Before public void createDisposableState() throws Exception {
        Context target = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("com.daniel.health.morrow.e2e", target.getPackageName());
        assertFalse(BuildConfig.MAPS_CONFIGURED);
        assertFalse(BuildConfig.GOOGLE_LOGIN_CONFIGURED);
        fixture = new Fixture();
        server = new MockWebServer();
        server.setDispatcher(fixture);
        server.start(InetAddress.getByName("127.0.0.1"), 0);
        memory = new MissionCollectionMemoryGateway(server.url("/").newBuilder().host("127.0.0.1").build().toString());
        main(() -> { state = new LiveState(clock::get); state.init(memory.gateway); });
    }

    @After public void discardDisposableState() throws Exception {
        try {
            main(() -> {
                if (state != null) { state.setVisible(false); state.onCleared(); }
                if (memory != null) memory.discard();
            });
            if (fixture != null) assertEquals("Navigation cannot create missions or write records", 0,
                    fixture.fallback.ensures.get() + fixture.fallback.completes.get() + fixture.fallback.recordWrites.get());
        } finally { if (server != null) server.shutdown(); }
    }

    @Test public void selectedHistoryLoadsItsMondayWeekWithoutReplacingTodaysCoachRecord() {
        loadToday();
        LocalDate selected = LocalDate.of(2026, 9, 30);
        main(() -> {
            state.scroll[0] = 320; state.scroll[1] = 180;
            state.select(selected);
            assertNull("A different date must not show the old payload while loading", state.dayRecord);
            assertEquals(TODAY.toString(), state.todayRecord.get("date").getAsString());
            assertEquals(0, state.scroll[0]); assertEquals(180, state.scroll[1]);
        });
        await(() -> ready(selected));
        main(() -> {
            assertEquals(LocalDate.of(2026, 9, 28), state.recordWeekStart());
            assertEquals(LocalDate.of(2026, 10, 4), state.recordWeekEnd());
            assertEquals(state.recordWeekStart(), state.recentCalendar.start);
            assertEquals(state.recordWeekEnd(), state.recentCalendar.end);
            assertEquals(TODAY.toString(), state.todayRecord.get("date").getAsString());
        });
        assertTrue(fixture.urls.stream().anyMatch(url -> url.contains("/records/calendar?")
                && url.contains("startDate=2026-09-28") && url.contains("endDate=2026-10-04")));
    }

    @Test public void periodAndTabChangesRetainHomeDateWhileStatisticsStayAnchoredToToday() {
        LocalDate selected = TODAY.minusWeeks(3);
        main(() -> state.select(selected)); await(() -> ready(selected));
        main(() -> { state.tab = 1; state.period(30); }); await(() -> ready(selected));
        main(() -> {
            assertEquals(selected, state.selected);
            assertEquals(TODAY.minusDays(29).toString(), state.statistics.get("testStart").getAsString());
            assertEquals(TODAY.toString(), state.statistics.get("testEnd").getAsString());
            state.tab = 0;
            assertEquals(selected.toString(), state.dayRecord.get("date").getAsString());
        });
    }

    @Test public void nullAndFutureSelectionsDoNotChangeDateScrollOrStartReads() {
        loadToday();
        int requests = fixture.urls.size();
        main(() -> {
            state.scroll[0] = 120;
            JsonObject before = state.dayRecord;
            state.select(null); state.select(TODAY.plusDays(1));
            assertEquals(TODAY, state.selected); assertSame(before, state.dayRecord);
            assertEquals(120, state.scroll[0]); assertFalse(state.loading);
        });
        assertEquals(requests, fixture.urls.size());
    }

    @Test public void supersededDelayedDateCannotReplaceTheLatestSelection() {
        LocalDate slow = TODAY.minusDays(9), latest = TODAY.minusDays(16);
        fixture.slowDate = slow;
        main(() -> state.select(slow));
        await(() -> fixture.slowSeen);
        main(() -> state.select(latest));
        await(() -> ready(latest));
        SystemClock.sleep(450);
        main(() -> {
            assertEquals(latest, state.selected);
            assertEquals(latest.toString(), state.dayRecord.get("date").getAsString());
            assertEquals(TODAY.toString(), state.todayRecord.get("date").getAsString());
            assertTrue(state.error.isEmpty());
        });
    }

    @Test public void midnightMovesTodaySelectionButKeepsAnExplicitHistoricalSelection() {
        loadToday();
        LocalDate tomorrow = TODAY.plusDays(1);
        clock.set(tomorrow); fixture.day(tomorrow);
        main(state::reload); await(() -> ready(tomorrow));
        main(() -> assertEquals(tomorrow, state.today));
        LocalDate history = TODAY.minusDays(4);
        main(() -> state.select(history)); await(() -> ready(history));
        clock.set(tomorrow.plusDays(1)); fixture.day(tomorrow.plusDays(1));
        main(state::reload); await(() -> ready(history));
        main(() -> {
            assertEquals(history, state.selected);
            assertEquals(tomorrow.plusDays(1).toString(), state.todayRecord.get("date").getAsString());
        });
    }

    @Test public void explicitlySelectingYesterdayAfterMidnightDoesNotJumpBackToToday() {
        loadToday();
        clock.set(TODAY.plusDays(1)); fixture.day(TODAY.plusDays(1));
        main(() -> state.select(TODAY)); await(() -> ready(TODAY));
        main(() -> {
            assertEquals(TODAY.plusDays(1), state.today);
            assertEquals(TODAY, state.selected);
            assertEquals(TODAY.toString(), state.dayRecord.get("date").getAsString());
        });
    }

    @Test public void confirmedSaveReloadsTheSavedDateWithoutForcingATabOrShowingAnOldPayload() {
        loadToday();
        LocalDate historical = TODAY.minusDays(10);
        main(() -> {
            state.tab = 1; state.scroll[0] = 80; state.scroll[1] = 160;
            state.recordChanged(RecordSaveEvent.confirmed("FOOD", "CREATED", historical, null));
            assertEquals(1, state.tab); assertEquals(historical, state.selected);
            assertNull(state.dayRecord); assertNotNull(state.todayRecord);
            assertEquals(80, state.scroll[0]); assertEquals(160, state.scroll[1]);
        });
        await(() -> ready(historical));
    }

    @Test public void coachExerciseCompletionKeepsCoachOpenAndPreservesItsScroll() {
        loadToday();
        main(() -> {
            state.tab = 2; state.scroll[2] = 360;
            state.recordChanged(RecordSaveEvent.confirmed("EXERCISE", "CREATED", TODAY, null));
            assertEquals(2, state.tab); assertEquals(360, state.scroll[2]);
        });
        await(() -> ready(TODAY));
        main(() -> { assertEquals(2, state.tab); assertEquals(360, state.scroll[2]); });
    }

    @Test public void uncertainSaveClearsAnOldPayloadWhenTheEditorReturnsADifferentDate() {
        loadToday();
        LocalDate historical = TODAY.minusDays(10);
        main(() -> {
            state.selected = historical;
            state.recordChanged(false);
            assertNull("A previous-date payload cannot be shown under the returned editor date", state.dayRecord);
            assertEquals(TODAY.toString(), state.todayRecord.get("date").getAsString());
            assertFalse(state.recordSaved);
        });
        await(() -> ready(historical));
    }

    private void loadToday() { main(state::reload); await(() -> ready(TODAY)); }
    private boolean ready(LocalDate expected) {
        return !state.loading && state.dayRecord != null && expected.equals(state.selected)
                && expected.toString().equals(state.dayRecord.get("date").getAsString())
                && !state.missionBusy && !state.workoutBusy
                && state.recentCalendar.status == com.daniel.health.morrow.data.CalendarRecordState.Status.READY;
    }
    private static void main(Runnable action) { InstrumentationRegistry.getInstrumentation().runOnMainSync(action); }
    private static void await(BooleanSupplier condition) {
        long deadline = SystemClock.uptimeMillis() + 7_000;
        while (SystemClock.uptimeMillis() < deadline) {
            boolean[] done = {false}; main(() -> done[0] = condition.getAsBoolean());
            if (done[0]) return;
            SystemClock.sleep(10);
        }
        fail("Synthetic home record state did not reach the expected date");
    }

    private static final class Fixture extends Dispatcher {
        final MissionCollectionFixture fallback = new MissionCollectionFixture();
        final List<String> urls = new CopyOnWriteArrayList<>();
        volatile LocalDate slowDate;
        volatile boolean slowSeen;
        Fixture() { day(TODAY); }
        void day(LocalDate date) {
            fallback.day.set(date); fallback.current.set(MissionCollectionFixture.collection(date, 2, 2));
        }
        @Override public MockResponse dispatch(RecordedRequest request) {
            String path = request.getRequestUrl().encodedPath();
            urls.add(request.getPath());
            if ("GET".equals(request.getMethod()) && path.endsWith("/daily-records")) {
                String requested = request.getRequestUrl().queryParameter("date");
                JsonObject daily = new JsonObject(); daily.addProperty("date", requested);
                daily.add("foods", new JsonArray()); daily.add("exercises", new JsonArray());
                daily.add("nutritionSummary", new JsonObject()); daily.add("exerciseSummary", new JsonObject());
                MockResponse response = json(daily);
                if (slowDate != null && slowDate.toString().equals(requested)) {
                    slowSeen = true; response.setBodyDelay(350, TimeUnit.MILLISECONDS);
                }
                return response;
            }
            if ("GET".equals(request.getMethod()) && path.endsWith("/records/calendar")) {
                JsonObject calendar = new JsonObject(); calendar.add("days", new JsonArray()); return json(calendar);
            }
            if ("GET".equals(request.getMethod()) && path.endsWith("/statistics")) {
                JsonObject statistics = new JsonObject();
                statistics.addProperty("testStart", request.getRequestUrl().queryParameter("startDate"));
                statistics.addProperty("testEnd", request.getRequestUrl().queryParameter("endDate"));
                return json(statistics);
            }
            return fallback.dispatch(request);
        }
        private static MockResponse json(JsonObject body) {
            return new MockResponse().setHeader("Content-Type", "application/json").setBody(body.toString());
        }
    }
}
