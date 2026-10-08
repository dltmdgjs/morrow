package com.daniel.health.morrow.data;

import com.google.gson.JsonObject;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Objects;

/** Main-thread range loading; no Android lifecycle, stored account data, or per-date requests. */
public final class CalendarRecordState {
    public enum Status { IDLE, LOADING, READY, ERROR }
    public interface Request { void cancel(); }
    public interface Callback {
        /** Gateway adapters use this guard before applying account/session failures. */
        boolean isCurrent();
        void onSuccess(JsonObject response);
        void onError(String message);
    }
    public interface Loader {
        Request load(LocalDate start, LocalDate end, Callback callback);
    }

    private static final String LOAD_ERROR = "기록 표시를 불러오지 못했어요. 다시 시도해 주세요.";
    private final Loader loader;
    private Runnable listener;
    private Request pending;
    private long generation;
    private boolean open;

    public YearMonth month;
    public LocalDate start, end;
    public Status status = Status.IDLE;
    public CalendarRecordSummary summary;
    public String error = "";

    public CalendarRecordState(Loader loader) { this.loader = Objects.requireNonNull(loader, "loader"); }

    /** The sheet owns this transient listener; close releases it with the request. */
    public void setListener(Runnable listener) { this.listener = listener; }
    public boolean isOpen() { return open; }

    /** Opening always reads fresh presence flags, including after a successful record mutation. */
    public void open(YearMonth month) {
        this.month = Objects.requireNonNull(month, "month");
        start = month.atDay(1);
        end = month.atEndOfMonth();
        open = true;
        load();
    }

    public void showMonth(YearMonth month) {
        Objects.requireNonNull(month, "month");
        this.month = month;
        showRange(month.atDay(1), month.atEndOfMonth());
    }

    /** Recent dates may cross a month boundary. Selection-only rerenders reuse the known range. */
    public void showRange(LocalDate start, LocalDate end) {
        Objects.requireNonNull(start, "start");
        Objects.requireNonNull(end, "end");
        if (end.isBefore(start)) throw new IllegalArgumentException("Calendar range must be ordered");
        if (open && start.equals(this.start) && end.equals(this.end)
                && (status == Status.READY || status == Status.LOADING)) return;
        this.start = start;
        this.end = end;
        month = YearMonth.from(start).equals(YearMonth.from(end)) ? YearMonth.from(start) : null;
        open = true;
        load();
    }

    public void retry() { if (open && status == Status.ERROR) load(); }

    /** Save, edit and deletion callbacks invalidate even an in-flight, pre-mutation response. */
    public void invalidate() {
        if (open) load();
        else { cancel(); summary = null; status = Status.IDLE; error = ""; }
    }

    /** Dismissal/account exit discards all account-scoped flags and ignores any queued callback. */
    public void close() {
        open = false;
        cancel();
        month = null;
        start = end = null;
        summary = null;
        status = Status.IDLE;
        error = "";
        listener = null;
    }

    private void load() {
        cancel();
        final long epoch = generation;
        final LocalDate requestedStart = start, requestedEnd = end;
        summary = null;
        status = Status.LOADING;
        error = "";
        emit();
        if (!current(epoch)) return;
        Request request;
        try {
            request = loader.load(requestedStart, requestedEnd, new Callback() {
                @Override public boolean isCurrent() { return accepts(epoch); }
                @Override public void onSuccess(JsonObject response) {
                    if (!accepts(epoch)) return;
                    CalendarRecordSummary parsed;
                    try { parsed = CalendarRecordSummary.parse(requestedStart, requestedEnd, response); }
                    catch (RuntimeException invalid) { fail(epoch, LOAD_ERROR); return; }
                    summary = parsed;
                    pending = null;
                    status = Status.READY;
                    emit();
                }

                @Override public void onError(String message) { fail(epoch, message); }
            });
        } catch (RuntimeException unavailable) {
            fail(epoch, LOAD_ERROR);
            return;
        }
        // Rejected session/validation callbacks can be synchronous; do not resurrect their call.
        if (accepts(epoch)) pending = request;
        else if (!current(epoch) && request != null) request.cancel();
    }

    private void fail(long epoch, String message) {
        if (!accepts(epoch)) return;
        pending = null;
        summary = null;
        status = Status.ERROR;
        error = message == null || message.trim().isEmpty() ? LOAD_ERROR : message;
        emit();
    }

    private boolean current(long epoch) { return open && generation == epoch; }
    private boolean accepts(long epoch) { return current(epoch) && status == Status.LOADING; }
    private void emit() { if (listener != null) listener.run(); }
    private void cancel() {
        generation++;
        Request request = pending;
        pending = null;
        if (request != null) request.cancel();
    }
}
