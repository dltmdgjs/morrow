package com.daniel.health.morrow.data;

/** In-memory display bookkeeping only; contains no coordinates, API keys or saved-state data. */
public final class MapDisplayState {
    public enum Connection { OFFLINE, UNVALIDATED, ONLINE, UNKNOWN }
    private final long timeoutMillis;
    private boolean visible, loaded, timedOut;
    private long deadline = -1;
    private int appliedRevision = -1;

    public MapDisplayState(long timeoutMillis) {
        if (timeoutMillis <= 0) throw new IllegalArgumentException("Positive map timeout required");
        this.timeoutMillis = timeoutMillis;
    }

    /** Hiding the map cancels its clock; returning gives the visible map a fresh loading window. */
    public void setVisible(boolean value, long now) {
        if (visible == value) return;
        visible = value;
        if (!visible) { deadline = -1; timedOut = false; }
        else if (!loaded) { timedOut = false; deadline = now + timeoutMillis; }
    }

    public void cameraUpdateStarted(long now) {
        loaded = false; timedOut = false;
        deadline = visible ? now + timeoutMillis : -1;
    }

    public boolean canApplyCamera(int revision, int width, int height) {
        return appliedRevision != revision && width > 0 && height > 0;
    }

    /** Call only after the SDK camera operation completes without throwing. */
    public boolean cameraApplied(int revision, int width, int height) {
        if (!canApplyCamera(revision, width, height)) return false;
        appliedRevision = revision;
        return true;
    }

    public int appliedRevision() { return appliedRevision; }
    public boolean isLoaded() { return loaded; }
    public boolean hasTimedOut() { return timedOut; }
    public boolean isVisible() { return visible; }

    public void loaded() { loaded = true; timedOut = false; deadline = -1; }

    /** Returns -1 when no timer should exist. Callers use a monotonic clock. */
    public long delayUntilTimeout(long now) {
        return !visible || loaded || timedOut || deadline < 0 ? -1 : Math.max(0, deadline - now);
    }

    public boolean timeout(long now) {
        if (!visible || loaded || timedOut || deadline < 0 || now < deadline) return false;
        timedOut = true; deadline = -1; return true;
    }

    public void reset() {
        visible = loaded = timedOut = false; deadline = -1; appliedRevision = -1;
    }

    public static Connection connection(boolean hasNetwork, boolean hasInternetCapability, boolean validated) {
        if (!hasNetwork || !hasInternetCapability) return Connection.OFFLINE;
        return validated ? Connection.ONLINE : Connection.UNVALIDATED;
    }
}
