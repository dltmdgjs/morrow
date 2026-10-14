package com.daniel.health.morrow.remote;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.Test;
import static org.junit.Assert.*;

/** Isolated clock/transport fixtures: no server, Android, account or saved records. */
public final class CatalogSearchTest {
    @Test public void initialPromptDoesNotScheduleOrCallTransport() {
        Fixture f = new Fixture();
        assertEquals(CatalogSearch.Status.PROMPT, f.controller.snapshot().status);
        assertEquals("", f.controller.snapshot().query);
        assertEquals(0, f.scheduler.jobs.size());
        assertEquals(0, f.searcher.calls.size());
        assertEquals(0, f.events.size());
    }

    @Test public void oneKoreanCharacterAndTrimmedInputSearchAfter250Millis() {
        Fixture f = new Fixture();
        f.controller.update("  밥  ");
        f.empty(CatalogSearch.Status.LOADING, "밥");
        assertEquals(250, CatalogSearch.INPUT_DELAY_MS);
        f.scheduler.advance(249);
        assertEquals(0, f.searcher.calls.size());
        f.scheduler.advance(1);
        assertEquals("밥", f.call(0).query);
    }

    @Test public void rapidTypingDebouncesOnlyTheLatestTerm() {
        Fixture f = new Fixture();
        f.controller.update("걷"); f.scheduler.advance(100);
        f.controller.update("걷기"); f.scheduler.advance(100);
        f.controller.update("빠른 걷기");
        assertTrue(f.scheduler.jobs.get(0).cancelled);
        assertTrue(f.scheduler.jobs.get(1).cancelled);
        f.scheduler.advance(249);
        assertEquals(0, f.searcher.calls.size());
        f.scheduler.advance(1);
        assertEquals(1, f.searcher.calls.size());
        assertEquals("빠른 걷기", f.call(0).query);
    }

    @Test public void changedTermImmediatelyClearsResultsAndCancelsLateSuccessAndError() {
        Fixture f = requested("밥");
        f.call(0).success(results("밥"));
        assertEquals(CatalogSearch.Status.READY, f.controller.snapshot().status);
        f.controller.update("국");
        f.empty(CatalogSearch.Status.LOADING, "국");
        f.scheduler.advance(250);
        f.controller.update("면");
        assertTrue(f.call(1).cancelled);
        int events = f.events.size();
        f.call(1).success(results("옛 국"));
        f.call(1).error(new ApiError(500, "ERROR", "옛 오류"));
        assertEquals(events, f.events.size());
        f.scheduler.advance(250);
        f.call(2).success(results("면"));
        assertEquals("면", f.controller.snapshot().results.get(0).getAsJsonObject().get("name").getAsString());
    }

    @Test public void blankAndNullInputCancelAndRemoveChoicesImmediately() {
        Fixture f = requested("밥");
        f.controller.update(" \t\n ");
        assertTrue(f.call(0).cancelled);
        f.empty(CatalogSearch.Status.PROMPT, "");
        int events = f.events.size();
        f.call(0).success(results("밥"));
        assertEquals(events, f.events.size());
        f.controller.update(null);
        f.scheduler.advance(1000);
        f.empty(CatalogSearch.Status.PROMPT, "");
        assertEquals(1, f.searcher.calls.size());
    }

    @Test public void equalNormalizedQueryDoesNotRepeatPendingRunningReadyOrEmptySearch() {
        Fixture f = new Fixture();
        f.controller.update("밥"); f.scheduler.advance(100);
        f.controller.update(" 밥 ");
        assertEquals(1, f.scheduler.jobs.size());
        f.scheduler.advance(150);
        f.controller.update("밥");
        assertEquals(1, f.searcher.calls.size());
        f.call(0).success(results("밥"));
        int events = f.events.size();
        f.controller.update("밥"); f.scheduler.advance(1000);
        assertEquals(events, f.events.size());
        assertEquals(1, f.searcher.calls.size());
        f.controller.update("없음"); f.scheduler.advance(250);
        f.call(1).success(new JsonArray());
        f.empty(CatalogSearch.Status.EMPTY, "없음");
        f.controller.update(" 없음 "); f.scheduler.advance(1000);
        assertEquals(2, f.searcher.calls.size());
    }

    @Test public void failureNeverAutoRetriesAndExplicitRetrySchedulesExactlyOneAttempt() {
        Fixture f = requested("밥");
        f.call(0).error(new ApiError(503, "UNAVAILABLE", "잠시 뒤 다시 시도해 주세요."));
        f.empty(CatalogSearch.Status.ERROR, "밥");
        assertEquals("잠시 뒤 다시 시도해 주세요.", f.controller.snapshot().message);
        f.controller.update(" 밥 "); f.scheduler.advance(10000);
        assertEquals(1, f.searcher.calls.size());
        f.controller.retry(); f.controller.retry();
        f.scheduler.advance(250);
        assertEquals(2, f.searcher.calls.size());
        f.call(1).success(results("밥"));
        f.controller.retry(); f.scheduler.advance(250);
        assertEquals(2, f.searcher.calls.size());
    }

    @Test public void exactly100CharactersAllowedButLongerTermInvalidAndNoRequest() {
        Fixture f = new Fixture();
        String limit = repeated('가', 100);
        f.controller.update(limit); f.scheduler.advance(250);
        assertEquals(limit, f.call(0).query);
        f.controller.update(limit + "나");
        assertTrue(f.call(0).cancelled);
        f.empty(CatalogSearch.Status.INVALID, limit + "나");
        f.controller.retry(); f.scheduler.advance(1000);
        assertEquals(1, f.searcher.calls.size());
    }

    @Test public void stopInvalidatesTimerAndInFlightCallbacksButSameTermCanRestart() {
        Fixture f = new Fixture();
        f.controller.update("밥");
        Job old = f.scheduler.jobs.get(0);
        f.controller.stop(); old.action.run();
        assertEquals(0, f.searcher.calls.size());
        f.controller.update("밥"); f.scheduler.advance(250);
        f.controller.stop();
        assertTrue(f.call(0).cancelled);
        int events = f.events.size();
        f.call(0).success(results("밥"));
        f.call(0).error(new ApiError(401, "SESSION_CHANGED", "이전 계정"));
        assertEquals(events, f.events.size());
        f.controller.update("밥"); f.scheduler.advance(250);
        assertEquals(2, f.searcher.calls.size());
    }

    @Test public void closeIsPermanentEvenIfCancelledRunnableIsDelivered() {
        Fixture f = new Fixture();
        f.controller.update("밥");
        Job old = f.scheduler.jobs.get(0);
        f.controller.close(); f.controller.close();
        int events = f.events.size();
        old.action.run(); f.controller.update("국"); f.controller.retry();
        f.scheduler.advance(10000);
        assertEquals(events, f.events.size());
        assertEquals(0, f.searcher.calls.size());
    }

    @Test public void changedSessionBeforeTimerPublishesUnauthorizedWithoutHttp() {
        Fixture f = new Fixture();
        f.controller.update("밥"); f.valid.set(false);
        f.scheduler.advance(250);
        f.empty(CatalogSearch.Status.ERROR, "밥");
        assertTrue(f.controller.snapshot().unauthorized);
        assertEquals(0, f.searcher.calls.size());
    }

    @Test public void changedSessionBeforeSuccessSuppressesOldAccountResults() {
        Fixture f = requested("밥");
        f.valid.set(false); f.call(0).success(results("다른 계정 결과"));
        f.empty(CatalogSearch.Status.ERROR, "밥");
        assertTrue(f.controller.snapshot().unauthorized);
        assertTrue(f.call(0).cancelled);
        f.valid.set(true); f.controller.retry(); f.scheduler.advance(1000);
        assertEquals(1, f.searcher.calls.size());
    }

    @Test public void changedSessionBeforeErrorDoesNotDisplayProviderError() {
        Fixture f = requested("밥");
        f.valid.set(false); f.call(0).error(new ApiError(500, "ERROR", "옛 계정 오류"));
        assertTrue(f.controller.snapshot().unauthorized);
        assertFalse(f.controller.snapshot().message.contains("옛 계정"));
    }

    @Test public void sessionCheckPrecedesDuplicateReadyQuerySuppression() {
        Fixture f = requested("밥"); f.call(0).success(results("밥"));
        f.valid.set(false); f.controller.update("밥");
        f.empty(CatalogSearch.Status.ERROR, "밥");
        assertTrue(f.controller.snapshot().unauthorized);
    }

    @Test public void transportUnauthorizedClearsResultsAndCannotRetryWithoutLogin() {
        Fixture f = requested("밥"); f.call(0).error(new ApiError(401, "AUTH_REQUIRED", "로그인해 주세요."));
        f.empty(CatalogSearch.Status.ERROR, "밥");
        assertTrue(f.controller.snapshot().unauthorized);
        f.controller.retry(); f.scheduler.advance(1000);
        assertEquals(1, f.searcher.calls.size());
    }

    @Test public void cancelledTransportCallbackIsIgnoredAndCanRestartOnNextInput() {
        Fixture f = requested("밥");
        int events = f.events.size();
        f.call(0).error(new ApiError(0, "CANCELLED", "취소"));
        assertEquals(events, f.events.size());
        f.call(0).success(results("밥"));
        assertEquals(events, f.events.size());
        f.controller.update("밥"); f.scheduler.advance(250);
        assertEquals(2, f.searcher.calls.size());
    }

    @Test public void nullPrimitiveAndOversizedResultsAreSafeErrors() {
        for (int mode = 0; mode < 4; mode++) {
            Fixture f = requested("밥");
            JsonArray invalid = new JsonArray();
            if (mode == 0) invalid = null;
            if (mode == 1) invalid.add(new JsonPrimitive("wrong envelope"));
            if (mode == 2) invalid.add((JsonObject) null);
            if (mode == 3) for (int i = 0; i < 101; i++) invalid.add(new JsonObject());
            f.call(0).success(invalid);
            f.empty(CatalogSearch.Status.ERROR, "밥");
            assertFalse(f.controller.snapshot().unauthorized);
        }
    }

    @Test public void oneHundredObjectResultsAllowedWithoutInventingFields() {
        Fixture f = requested("밥"); JsonArray valid = new JsonArray();
        for (int i = 0; i < 100; i++) valid.add(new JsonObject());
        f.call(0).success(valid);
        assertEquals(CatalogSearch.Status.READY, f.controller.snapshot().status);
        assertEquals(100, f.controller.snapshot().results.size());
        assertEquals(0, f.controller.snapshot().results.get(0).getAsJsonObject().size());
    }

    @Test public void snapshotsAndTransportInputCannotMutateTheStoredResults() {
        Fixture f = requested("밥"); JsonArray source = results("밥");
        f.call(0).success(source);
        source.get(0).getAsJsonObject().addProperty("name", "변경");
        f.events.get(f.events.size() - 1).results.get(0).getAsJsonObject().addProperty("name", "변경2");
        f.controller.snapshot().results.remove(0);
        assertEquals("밥", f.controller.snapshot().results.get(0).getAsJsonObject().get("name").getAsString());
    }

    @Test public void repeatedTerminalCallbacksDoNotOverwriteTheFirstResult() {
        Fixture f = requested("밥");
        f.call(0).success(results("밥")); int events = f.events.size();
        f.call(0).error(new ApiError(500, "ERROR", "늦은 오류"));
        f.call(0).success(new JsonArray());
        assertEquals(events, f.events.size());
        assertEquals(CatalogSearch.Status.READY, f.controller.snapshot().status);
    }

    @Test public void synchronousSearcherDoesNotRestoreACompletedRequestHandle() {
        Fixture f = new Fixture(); f.searcher.synchronous = results("밥");
        f.controller.update("밥"); f.scheduler.advance(250);
        assertEquals(CatalogSearch.Status.READY, f.controller.snapshot().status);
        assertTrue(f.call(0).cancelled);
        int events = f.events.size(); f.controller.stop(); f.call(0).error(new ApiError(500, "ERROR", "오류"));
        assertEquals(events, f.events.size());
    }

    @Test public void synchronousSchedulerDoesNotRestoreAnExpiredTimerHandle() {
        Fixture f = new Fixture(); f.scheduler.synchronous = true;
        f.controller.update("밥");
        assertEquals(1, f.searcher.calls.size());
        assertTrue(f.scheduler.jobs.get(0).cancelled);
        f.call(0).success(results("밥"));
        assertEquals(CatalogSearch.Status.READY, f.controller.snapshot().status);
    }

    @Test public void loadingListenerMayCloseWithoutScheduling() {
        Fixture f = new Fixture(); f.listener = snapshot -> {
            if (snapshot.status == CatalogSearch.Status.LOADING) f.controller.close();
        };
        f.controller.update("밥"); f.scheduler.advance(1000);
        assertEquals(0, f.scheduler.jobs.size());
        assertEquals(0, f.searcher.calls.size());
    }

    @Test public void listenerReentrantQueryNeverInstallsAnOlderRequestHandle() {
        Fixture f = new Fixture(); f.searcher.synchronous = results("밥");
        f.listener = snapshot -> {
            if (snapshot.status == CatalogSearch.Status.READY && snapshot.query.equals("밥")) f.controller.update("국");
        };
        f.controller.update("밥"); f.scheduler.advance(250);
        f.empty(CatalogSearch.Status.LOADING, "국");
        assertTrue(f.call(0).cancelled);
        f.scheduler.advance(250);
        assertEquals(2, f.searcher.calls.size());
        assertEquals("국", f.call(1).query);
        assertEquals("국", f.controller.snapshot().query);
    }

    @Test public void requestSetupExceptionIsSafeAndCanBeExplicitlyRetried() {
        Fixture f = new Fixture(); f.searcher.fail = true;
        f.controller.update("밥"); f.scheduler.advance(250);
        f.empty(CatalogSearch.Status.ERROR, "밥");
        assertFalse(f.controller.snapshot().message.contains("secret"));
        f.searcher.fail = false; f.controller.retry(); f.scheduler.advance(250);
        assertEquals(1, f.searcher.calls.size());
    }

    @Test public void schedulerExceptionIsSafeAndCanBeExplicitlyRetried() {
        Fixture f = new Fixture(); f.scheduler.fail = true;
        f.controller.update("밥"); f.empty(CatalogSearch.Status.ERROR, "밥");
        f.scheduler.fail = false; f.controller.retry(); f.scheduler.advance(250);
        assertEquals(1, f.searcher.calls.size());
    }

    @Test public void nullAndUnboundedErrorMessagesUseSafeFallback() {
        Fixture f = requested("밥"); f.call(0).error(null);
        f.empty(CatalogSearch.Status.ERROR, "밥");
        f.controller.retry(); f.scheduler.advance(250);
        f.call(1).error(new ApiError(500, "ERROR", repeated('x', 1001)));
        assertTrue(f.controller.snapshot().message.length() < 1000);
    }

    private static Fixture requested(String query) {
        Fixture f = new Fixture(); f.controller.update(query); f.scheduler.advance(250); return f;
    }
    private static JsonArray results(String name) {
        JsonObject result = new JsonObject(); result.addProperty("id", 17); result.addProperty("name", name);
        JsonArray array = new JsonArray(); array.add(result); return array;
    }
    private static String repeated(char value, int count) {
        StringBuilder text = new StringBuilder(); for (int i = 0; i < count; i++) text.append(value); return text.toString();
    }

    private static final class Fixture {
        final FakeScheduler scheduler = new FakeScheduler();
        final FakeSearcher searcher = new FakeSearcher();
        final AtomicBoolean valid = new AtomicBoolean(true);
        final List<CatalogSearch.Snapshot> events = new ArrayList<>();
        java.util.function.Consumer<CatalogSearch.Snapshot> listener;
        final CatalogSearch controller = new CatalogSearch(scheduler, searcher, valid::get, snapshot -> {
            events.add(snapshot); if (listener != null) listener.accept(snapshot);
        });
        Call call(int index) { return searcher.calls.get(index); }
        void empty(CatalogSearch.Status status, String query) {
            CatalogSearch.Snapshot value = controller.snapshot();
            assertEquals(status, value.status); assertEquals(query, value.query); assertEquals(0, value.results.size());
        }
    }
    private static final class Job implements CatalogSearch.Cancel {
        final Runnable action; final long time; boolean cancelled, delivered;
        Job(Runnable action, long time) { this.action = action; this.time = time; }
        public void cancel() { cancelled = true; }
    }
    private static final class FakeScheduler implements CatalogSearch.Scheduler {
        final List<Job> jobs = new ArrayList<>(); long now; boolean synchronous, fail;
        public CatalogSearch.Cancel schedule(Runnable action, long delayMillis) {
            if (fail) throw new IllegalStateException("secret timer failure");
            Job job = new Job(action, now + delayMillis); jobs.add(job);
            if (synchronous) { job.delivered = true; action.run(); }
            return job;
        }
        void advance(long duration) {
            now += duration;
            for (Job job : new ArrayList<>(jobs)) if (!job.cancelled && !job.delivered && job.time <= now) {
                job.delivered = true; job.action.run();
            }
        }
    }
    private static final class Call implements CatalogSearch.Cancel {
        final String query; final HealthGateway.Callback<JsonArray> callback; boolean cancelled;
        Call(String query, HealthGateway.Callback<JsonArray> callback) { this.query = query; this.callback = callback; }
        public void cancel() { cancelled = true; }
        void success(JsonArray value) { callback.onSuccess(value); }
        void error(ApiError value) { callback.onError(value); }
    }
    private static final class FakeSearcher implements CatalogSearch.Searcher {
        final List<Call> calls = new ArrayList<>(); JsonArray synchronous; boolean fail;
        public CatalogSearch.Cancel search(String query, HealthGateway.Callback<JsonArray> callback) {
            if (fail) throw new IllegalStateException("secret request failure");
            Call call = new Call(query, callback); calls.add(call);
            if (synchronous != null) callback.onSuccess(synchronous);
            return call;
        }
    }
}
