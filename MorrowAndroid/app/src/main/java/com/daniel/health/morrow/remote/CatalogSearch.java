package com.daniel.health.morrow.remote;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** Read-only catalog search. Calls, scheduling and callbacks must run on the UI thread. */
public final class CatalogSearch {
    public static final long INPUT_DELAY_MS = 250;
    private static final int MAX_QUERY_LENGTH = 100;
    private static final int MAX_RESULTS = 100;

    public interface Cancel { void cancel(); }
    public interface Scheduler { Cancel schedule(Runnable action, long delayMillis); }
    public interface Searcher { Cancel search(String query, HealthGateway.Callback<JsonArray> callback); }
    public enum Status { PROMPT, INVALID, LOADING, READY, EMPTY, ERROR }

    /** Every publication and getter owns a separate copy, including nested result objects. */
    public static final class Snapshot {
        public final Status status;
        public final String query;
        public final JsonArray results;
        public final String message;
        public final boolean unauthorized;

        private Snapshot(Status status, String query, JsonArray results, String message,
                         boolean unauthorized) {
            this.status = status;
            this.query = query;
            this.results = results == null ? new JsonArray() : results.deepCopy();
            this.message = message;
            this.unauthorized = unauthorized;
        }

        private Snapshot copy() { return new Snapshot(status, query, results, message, unauthorized); }
    }

    private static final String FAILED = "검색 결과를 불러오지 못했어요. 다시 시도해 주세요.";
    private static final String AUTH_REQUIRED = "로그인이 필요해요. 다시 로그인해 주세요.";
    private final Scheduler scheduler;
    private final Searcher searcher;
    private final BooleanSupplier sessionValid;
    private final Consumer<Snapshot> listener;
    private Snapshot snapshot = new Snapshot(Status.PROMPT, "", null, "검색어를 입력해 주세요.", false);
    private Timer pending;
    private Request request;
    private long generation;
    private String requestKey;
    private boolean closed;

    private static final class Timer {
        Cancel handle;
        boolean started;
    }

    private static final class Request {
        Cancel handle;
        boolean completed;
    }

    public CatalogSearch(Scheduler scheduler, Searcher searcher, BooleanSupplier sessionValid,
                         Consumer<Snapshot> listener) {
        this.scheduler = Objects.requireNonNull(scheduler);
        this.searcher = Objects.requireNonNull(searcher);
        this.sessionValid = Objects.requireNonNull(sessionValid);
        this.listener = Objects.requireNonNull(listener);
    }

    public Snapshot snapshot() { return snapshot.copy(); }

    /** Clear stale choices immediately, then request only after typing pauses. */
    public void update(String rawQuery) {
        if (closed) return;
        String query = rawQuery == null ? "" : rawQuery.trim();
        if (!validSession()) {
            cancelWork();
            publish(Status.ERROR, query, null, AUTH_REQUIRED, true);
            return;
        }
        if (query.isEmpty()) {
            cancelWork();
            publish(Status.PROMPT, query, null, "검색어를 입력해 주세요.", false);
            return;
        }
        if (query.length() > MAX_QUERY_LENGTH) {
            cancelWork();
            publish(Status.INVALID, query, null, "검색어는 100자 이내로 입력해 주세요.", false);
            return;
        }
        // Re-rendering, trimming and rotation must not repeat either a completed request
        // or a failed request. The latter can be retried explicitly through retry().
        if (query.equals(requestKey)) return;
        begin(query);
    }

    /** One explicit attempt; never schedules an automatic error retry. */
    public void retry() {
        if (closed || snapshot.status != Status.ERROR || snapshot.unauthorized
                || snapshot.query.isEmpty() || snapshot.query.length() > MAX_QUERY_LENGTH) return;
        if (!validSession()) {
            cancelWork();
            publish(Status.ERROR, snapshot.query, null, AUTH_REQUIRED, true);
            return;
        }
        begin(snapshot.query);
    }

    /** Hiding or switching modes cancels reads, not a separate record-save request. */
    public void stop() { if (!closed) cancelWork(); }

    /** Permanent disposal; callbacks and subsequent input cannot revive this controller. */
    public void close() {
        if (closed) return;
        closed = true;
        cancelWork();
    }

    private void begin(String query) {
        cancelWork();
        requestKey = query;
        long epoch = generation;
        publish(Status.LOADING, query, null, "검색 중…", false);
        // Publishing can synchronously dismiss the UI or select a different query.
        if (!current(epoch)) return;
        Timer timer = new Timer();
        pending = timer;
        try {
            Cancel handle = scheduler.schedule(() -> launch(timer, epoch, query), INPUT_DELAY_MS);
            timer.handle = handle;
            // A synchronous scheduler may have already delivered the runnable. Do not
            // overwrite a newer pending timer with the handle returned by the old one.
            if (closed || generation != epoch || pending != timer || timer.started) cancel(handle);
        } catch (RuntimeException unavailable) {
            if (!timer.started && generation == epoch && pending == timer && current(epoch)) {
                pending = null;
                publish(Status.ERROR, query, null, FAILED, false);
            }
        }
    }

    private void launch(Timer timer, long epoch, String query) {
        if (pending != timer || timer.started || !current(epoch)) return;
        timer.started = true;
        pending = null;
        Request operation = new Request();
        request = operation;
        try {
            Cancel handle = searcher.search(query, new HealthGateway.Callback<JsonArray>() {
                @Override public void onSuccess(JsonArray value) {
                    if (!live(operation, epoch)) return;
                    operation.completed = true;
                    request = null;
                    final JsonArray results;
                    try { results = checkedResults(value); }
                    catch (RuntimeException invalid) {
                        publish(Status.ERROR, query, null, FAILED, false);
                        return;
                    }
                    publish(results.size() == 0 ? Status.EMPTY : Status.READY, query, results,
                            results.size() == 0 ? "검색 결과가 없어요. 다른 이름으로 검색해 주세요." : "", false);
                }

                @Override public void onError(ApiError error) {
                    if (!live(operation, epoch)) return;
                    operation.completed = true;
                    request = null;
                    if (error != null && "CANCELLED".equals(error.code)) {
                        // Cancellation is not a search failure. Detach the key so a later
                        // explicit update after the screen is shown can restart the read.
                        requestKey = null;
                        return;
                    }
                    boolean unauthorized = error != null && error.isUnauthorized();
                    publish(Status.ERROR, query, null, safeMessage(error), unauthorized);
                }
            });
            operation.handle = handle;
            if (closed || generation != epoch || request != operation || operation.completed) cancel(handle);
        } catch (RuntimeException unavailable) {
            if (!operation.completed && request == operation && current(epoch)) {
                operation.completed = true;
                request = null;
                publish(Status.ERROR, query, null, FAILED, false);
            }
        }
    }

    private boolean live(Request operation, long epoch) {
        return request == operation && !operation.completed && current(epoch);
    }

    private boolean current(long epoch) {
        if (closed || epoch != generation) return false;
        if (validSession()) return true;
        String query = snapshot.query;
        cancelWork();
        publish(Status.ERROR, query, null, AUTH_REQUIRED, true);
        return false;
    }

    private boolean validSession() {
        try { return sessionValid.getAsBoolean(); }
        catch (RuntimeException invalid) { return false; }
    }

    private void cancelWork() {
        generation++;
        requestKey = null;
        Timer oldTimer = pending;
        Request oldRequest = request;
        pending = null;
        request = null;
        // Detach and advance the epoch first: cancel() may synchronously deliver a callback.
        if (oldTimer != null) cancel(oldTimer.handle);
        if (oldRequest != null) cancel(oldRequest.handle);
    }

    private void publish(Status status, String query, JsonArray results, String message, boolean unauthorized) {
        snapshot = new Snapshot(status, query, results, message, unauthorized);
        listener.accept(snapshot.copy());
    }

    private static JsonArray checkedResults(JsonArray value) {
        if (value == null || value.size() > MAX_RESULTS) throw new IllegalArgumentException();
        for (JsonElement item : value) if (item == null || !item.isJsonObject()) throw new IllegalArgumentException();
        return value.deepCopy();
    }

    private static String safeMessage(ApiError error) {
        if (error == null || error.message == null || error.message.trim().isEmpty()
                || error.message.length() > 1000) return FAILED;
        return error.message;
    }

    private static void cancel(Cancel handle) {
        if (handle == null) return;
        try { handle.cancel(); }
        catch (RuntimeException ignored) { /* Epoch/identity guards already invalidate this handle. */ }
    }
}
