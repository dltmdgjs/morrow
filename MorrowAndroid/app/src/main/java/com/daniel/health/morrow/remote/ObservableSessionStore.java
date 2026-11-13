package com.daniel.health.morrow.remote;

/** Observe every persistence boundary, including transport refresh/expiry, without exposing tokens. */
final class ObservableSessionStore implements SessionStore {
    private final SessionStore delegate;
    private final Runnable changed;

    ObservableSessionStore(SessionStore delegate, Runnable changed) {
        this.delegate = delegate;
        this.changed = changed;
    }
    @Override public SessionSnapshot current() { return delegate.current(); }
    @Override public void replace(SessionSnapshot next) { try { delegate.replace(next); } finally { changed.run(); } }
    @Override public boolean replaceIfCurrent(SessionSnapshot expected, SessionSnapshot next) {
        try { return delegate.replaceIfCurrent(expected, next); }
        finally { changed.run(); }
    }
    @Override public boolean replacePreservingMenuComparisonConsent(SessionSnapshot expected, SessionSnapshot next) {
        try { return delegate.replacePreservingMenuComparisonConsent(expected, next); }
        finally { changed.run(); }
    }
    @Override public boolean updateMenuComparisonConsent(SessionSnapshot expected, int version) {
        try { return delegate.updateMenuComparisonConsent(expected, version); }
        finally { changed.run(); }
    }
    @Override public boolean updateMealGuidanceConsent(SessionSnapshot expected, int version) {
        try { return delegate.updateMealGuidanceConsent(expected, version); }
        finally { changed.run(); }
    }
    @Override public boolean clearIfCurrent(SessionSnapshot expected) {
        try { return delegate.clearIfCurrent(expected); }
        finally { changed.run(); }
    }
    @Override public SessionSnapshot clear() {
        try { return delegate.clear(); }
        finally { changed.run(); }
    }
    @Override public boolean lastClearWasPersistent() { return delegate.lastClearWasPersistent(); }
}
