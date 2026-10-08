package com.daniel.health.morrow.data;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;
import static org.junit.Assert.*;

/** Controlled callbacks: no Android runtime, network or timing sleeps are required. */
public final class CalendarRecordStateTest {
    private static final YearMonth OCTOBER = YearMonth.of(2026, 10);

    @Test public void openingMonthUsesExactlyOneInclusiveRangeRequest() {
        FakeLoader loader = new FakeLoader(); CalendarRecordState state = new CalendarRecordState(loader);
        state.open(YearMonth.of(2024, 2));
        assertEquals(1, loader.requests.size());
        assertEquals(LocalDate.of(2024, 2, 1), loader.last().start);
        assertEquals(LocalDate.of(2024, 2, 29), loader.last().end);
        assertEquals(CalendarRecordState.Status.LOADING, state.status); assertNull(state.summary);
    }

    @Test public void dateSelectionAndRerenderOfSameMonthDoNotRefetch() {
        FakeLoader loader = new FakeLoader(); CalendarRecordState state = new CalendarRecordState(loader);
        state.open(OCTOBER); state.showMonth(OCTOBER); state.showMonth(OCTOBER);
        assertEquals(1, loader.requests.size());
        loader.last().success(empty()); state.showMonth(OCTOBER);
        assertEquals(1, loader.requests.size()); assertEquals(CalendarRecordState.Status.READY, state.status);
    }

    @Test public void recentWeekCrossesMonthBoundaryInOneRequestAndReusesSameReadyRange() {
        FakeLoader loader = new FakeLoader(); CalendarRecordState state = new CalendarRecordState(loader);
        LocalDate start = LocalDate.of(2026, 9, 28), end = LocalDate.of(2026, 10, 4);
        state.showRange(start, end); state.showRange(start, end);
        assertEquals(start, loader.last().start); assertEquals(end, loader.last().end);
        assertEquals(1, loader.requests.size()); assertNull(state.month);
        loader.last().success(empty()); state.showRange(start, end);
        assertEquals(1, loader.requests.size());
        assertNotNull(state.summary.day(start)); assertNotNull(state.summary.day(end));
    }

    @Test public void navigationCancelsOldMonthAndRejectsLateSuccessOrFailure() {
        FakeLoader loader = new FakeLoader(); CalendarRecordState state = new CalendarRecordState(loader);
        state.open(OCTOBER); Pending old = loader.last();
        state.showMonth(OCTOBER.minusMonths(1)); Pending current = loader.last();
        assertEquals(1, old.cancels); assertFalse(old.callback.isCurrent());
        old.success(record("2026-10-01")); old.failure("old error");
        assertEquals(CalendarRecordState.Status.LOADING, state.status); assertNull(state.summary); assertEquals("", state.error);
        current.success(record("2026-09-02"));
        assertEquals(CalendarRecordState.Status.READY, state.status);
        assertTrue(state.summary.day(LocalDate.of(2026, 9, 2)).hasFood);
        assertNull(state.summary.day(LocalDate.of(2026, 10, 1)));
    }

    @Test public void loadingTheNextMonthNeverRetainsPreviousMonthDots() {
        FakeLoader loader = new FakeLoader(); CalendarRecordState state = new CalendarRecordState(loader);
        state.open(OCTOBER); loader.last().success(record("2026-10-01"));
        state.showMonth(OCTOBER.minusMonths(1));
        assertEquals(CalendarRecordState.Status.LOADING, state.status); assertNull(state.summary);
    }

    @Test public void failureIsUnknownNotEmptyAndCanRetryTheSameRange() {
        FakeLoader loader = new FakeLoader(); CalendarRecordState state = new CalendarRecordState(loader);
        state.open(OCTOBER); loader.last().failure("연결을 확인해 주세요.");
        assertEquals(CalendarRecordState.Status.ERROR, state.status); assertNull(state.summary);
        assertEquals("연결을 확인해 주세요.", state.error);
        state.retry(); assertEquals(2, loader.requests.size()); assertEquals("", state.error);
        loader.last().success(empty());
        assertEquals(CalendarRecordState.Status.READY, state.status); assertFalse(state.summary.day(OCTOBER.atDay(1)).hasFood);
    }

    @Test public void malformedOrWrongRangeResponseIsFailureNotEmpty() {
        FakeLoader loader = new FakeLoader(); CalendarRecordState state = new CalendarRecordState(loader);
        state.open(OCTOBER); loader.last().success(new JsonObject());
        assertEquals(CalendarRecordState.Status.ERROR, state.status); assertNull(state.summary); assertFalse(state.error.isEmpty());
        state.retry(); loader.last().success(record("2026-09-01"));
        assertEquals(CalendarRecordState.Status.ERROR, state.status); assertNull(state.summary);
    }

    @Test public void mutationInvalidationCancelsPreSaveReplyAndLoadsFreshFlags() {
        FakeLoader loader = new FakeLoader(); CalendarRecordState state = new CalendarRecordState(loader);
        state.open(OCTOBER); Pending beforeSave = loader.last();
        state.invalidate(); Pending afterSave = loader.last();
        assertEquals(1, beforeSave.cancels); assertEquals(2, loader.requests.size());
        beforeSave.success(record("2026-10-01")); assertNull(state.summary);
        afterSave.success(empty()); assertFalse(state.summary.day(OCTOBER.atDay(1)).hasFood);
        state.showRange(OCTOBER.atDay(1), OCTOBER.atEndOfMonth()); assertEquals(2, loader.requests.size());
    }

    @Test public void mutationInvalidationRefreshesAlreadyReadyDots() {
        FakeLoader loader = new FakeLoader(); CalendarRecordState state = new CalendarRecordState(loader);
        state.open(OCTOBER); loader.last().success(record("2026-10-01"));
        state.invalidate(); assertNull(state.summary); assertEquals(CalendarRecordState.Status.LOADING, state.status);
        loader.last().success(empty()); assertFalse(state.summary.day(OCTOBER.atDay(1)).hasFood);
    }

    @Test public void recentRefreshThenReloadRangeStartsExactlyOneFreshRequest() {
        for (boolean alreadyReady : new boolean[]{false, true}) {
            FakeLoader loader = new FakeLoader(); CalendarRecordState state = new CalendarRecordState(loader);
            LocalDate start = OCTOBER.atDay(1), end = OCTOBER.atDay(7);
            state.showRange(start, end); Pending original = loader.last();
            if (alreadyReady) original.success(record("2026-10-01"));
            state.invalidate(); Pending fresh = loader.last();
            state.showRange(start, end); state.showRange(start, end);
            assertEquals(2, loader.requests.size()); assertNull(state.summary);
            original.success(record("2026-10-01")); assertNull(state.summary);
            fresh.success(empty()); assertEquals(CalendarRecordState.Status.READY, state.status);
            assertFalse(state.summary.day(start).hasFood);
        }
    }

    @Test public void dismissCancelsClearsDataAndReleasesTheSheetListener() {
        FakeLoader loader = new FakeLoader(); CalendarRecordState state = new CalendarRecordState(loader);
        AtomicInteger renders = new AtomicInteger(); state.setListener(renders::incrementAndGet);
        state.open(OCTOBER); Pending request = loader.last(); assertEquals(1, renders.get());
        state.close(); request.success(record("2026-10-01")); request.failure("late failure");
        assertEquals(1, request.cancels); assertEquals(1, renders.get()); assertFalse(state.isOpen());
        assertEquals(CalendarRecordState.Status.IDLE, state.status); assertNull(state.month); assertNull(state.start); assertNull(state.end); assertNull(state.summary);
        state.invalidate(); assertEquals(1, loader.requests.size());
        state.open(OCTOBER); assertEquals(2, loader.requests.size()); assertEquals(1, renders.get());
    }

    @Test public void reopenAlwaysRefreshesAndCannotAcceptPreviousSheetReply() {
        FakeLoader loader = new FakeLoader(); CalendarRecordState state = new CalendarRecordState(loader);
        state.open(OCTOBER); Pending firstSheet = loader.last(); state.close(); state.open(OCTOBER);
        firstSheet.success(record("2026-10-01")); assertNull(state.summary);
        loader.last().success(empty()); assertEquals(CalendarRecordState.Status.READY, state.status);
        state.open(OCTOBER); assertEquals(3, loader.requests.size()); assertNull(state.summary);
    }

    @Test public void callbacksCanOnlySettleTheirGenerationOnce() {
        FakeLoader loader = new FakeLoader(); CalendarRecordState state = new CalendarRecordState(loader);
        state.open(OCTOBER); Pending request = loader.last(); request.success(record("2026-10-01"));
        assertFalse(request.callback.isCurrent()); request.success(empty()); request.failure("duplicate failure");
        assertEquals(CalendarRecordState.Status.READY, state.status); assertTrue(state.summary.day(OCTOBER.atDay(1)).hasFood);
    }

    @Test public void synchronousCompletionDoesNotResurrectPendingRequest() {
        AtomicInteger cancels = new AtomicInteger();
        CalendarRecordState state = new CalendarRecordState((start, end, callback) -> {
            callback.onSuccess(empty()); return cancels::incrementAndGet;
        });
        state.open(OCTOBER); assertEquals(CalendarRecordState.Status.READY, state.status);
        state.close(); assertEquals(0, cancels.get());
    }

    @Test public void synchronousSessionFailureIsRetryableAndNotRetained() {
        AtomicInteger calls = new AtomicInteger(), cancels = new AtomicInteger();
        CalendarRecordState state = new CalendarRecordState((start, end, callback) -> {
            calls.incrementAndGet(); callback.onError("로그인이 필요해요."); return cancels::incrementAndGet;
        });
        state.open(OCTOBER); assertEquals(CalendarRecordState.Status.ERROR, state.status);
        state.retry(); assertEquals(2, calls.get()); state.close(); assertEquals(0, cancels.get());
    }

    @Test public void dismissalDuringLoadingNotificationDoesNotStartRequest() {
        FakeLoader loader = new FakeLoader(); CalendarRecordState state = new CalendarRecordState(loader);
        state.setListener(state::close); state.open(OCTOBER);
        assertEquals(0, loader.requests.size()); assertEquals(CalendarRecordState.Status.IDLE, state.status);
    }

    @Test public void loaderFailureAndBlankMessageStillProduceVisibleUnknownState() {
        CalendarRecordState throwing = new CalendarRecordState((start, end, callback) -> { throw new IllegalStateException(); });
        throwing.open(OCTOBER); assertEquals(CalendarRecordState.Status.ERROR, throwing.status); assertFalse(throwing.error.isEmpty());
        FakeLoader loader = new FakeLoader(); CalendarRecordState state = new CalendarRecordState(loader);
        state.open(OCTOBER); loader.last().failure("  "); assertEquals(CalendarRecordState.Status.ERROR, state.status); assertFalse(state.error.trim().isEmpty());
    }

    @Test public void failedRecentRangeCanRefreshWithoutReplacingKnownSuccessfulRangeUnnecessarily() {
        FakeLoader loader = new FakeLoader(); CalendarRecordState state = new CalendarRecordState(loader);
        LocalDate start = OCTOBER.atDay(1), end = OCTOBER.atDay(7);
        state.showRange(start, end); loader.last().failure("offline"); state.showRange(start, end);
        assertEquals(2, loader.requests.size());
        loader.last().success(empty()); state.showRange(start, end); assertEquals(2, loader.requests.size());
        state.showRange(start.plusDays(1), end.plusDays(1)); assertEquals(3, loader.requests.size()); assertNull(state.summary);
    }

    @Test public void invalidRangesNeverStartRequestsOrChangeCurrentState() {
        FakeLoader loader = new FakeLoader(); CalendarRecordState state = new CalendarRecordState(loader);
        assertThrows(IllegalArgumentException.class, () -> state.showRange(OCTOBER.atDay(7), OCTOBER.atDay(1)));
        assertEquals(0, loader.requests.size()); assertEquals(CalendarRecordState.Status.IDLE, state.status);
    }

    private static JsonObject empty() { return JsonParser.parseString("{\"days\":[]}").getAsJsonObject(); }
    private static JsonObject record(String date) {
        return JsonParser.parseString("{\"days\":[{\"date\":\"" + date + "\",\"hasFood\":true,\"hasExercise\":false,\"hasWeight\":true}]}").getAsJsonObject();
    }
    private static final class FakeLoader implements CalendarRecordState.Loader {
        final List<Pending> requests = new ArrayList<>();
        @Override public CalendarRecordState.Request load(LocalDate start, LocalDate end, CalendarRecordState.Callback callback) {
            Pending request = new Pending(start, end, callback); requests.add(request); return request;
        }
        Pending last() { return requests.get(requests.size() - 1); }
    }
    private static final class Pending implements CalendarRecordState.Request {
        final LocalDate start, end; final CalendarRecordState.Callback callback; int cancels;
        Pending(LocalDate start, LocalDate end, CalendarRecordState.Callback callback) { this.start = start; this.end = end; this.callback = callback; }
        @Override public void cancel() { cancels++; }
        void success(JsonObject value) { callback.onSuccess(value); }
        void failure(String message) { callback.onError(message); }
    }
}
