package com.daniel.health.morrow.data;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** One foreground attempt; stores pending provider names, never coordinates or saved state. */
public final class CurrentLocationAttempt {
    public enum Outcome { WAITING, ACCEPTED, EXHAUSTED, IGNORED }
    private static final long MAX_AGE_NANOS = 60_000_000_000L;
    private final Set<String> pending;
    private boolean active;

    public CurrentLocationAttempt(List<String> providers) {
        pending = new LinkedHashSet<>(providers);
        active = !pending.isEmpty();
    }

    /** A failed provider must not end other providers' requests in the same bounded attempt. */
    public Outcome complete(String provider, Fix fix, long nowElapsedNanos) {
        if (!active || !pending.remove(provider)) return Outcome.IGNORED;
        if (isUsable(fix, nowElapsedNanos)) {
            active = false; pending.clear();
            return Outcome.ACCEPTED;
        }
        if (pending.isEmpty()) {
            active = false;
            return Outcome.EXHAUSTED;
        }
        return Outcome.WAITING;
    }

    /** Called on the deadline, foreground exit, or permission loss. Late fixes cannot win. */
    public void cancel() { active = false; pending.clear(); }

    public static List<String> providers(List<String> enabled) {
        if (enabled == null) return Collections.emptyList();
        List<String> result = new ArrayList<>();
        if (enabled.contains("fused")) result.add("fused");
        if (enabled.contains("network")) result.add("network");
        // LocationManager applies the user's coarse/fine permission to each returned coordinate.
        if (enabled.contains("gps")) result.add("gps");
        return Collections.unmodifiableList(result);
    }

    public static boolean isUsable(Fix fix, long nowElapsedNanos) {
        return fix != null && Double.isFinite(fix.latitude) && Double.isFinite(fix.longitude)
                && fix.latitude >= -90 && fix.latitude <= 90
                && fix.longitude >= -180 && fix.longitude <= 180
                && fix.elapsedNanos > 0 && nowElapsedNanos >= fix.elapsedNanos
                && nowElapsedNanos - fix.elapsedNanos <= MAX_AGE_NANOS;
    }

    /** Detached validation input only; an attempt never retains this object. */
    public static final class Fix {
        public final double latitude, longitude;
        public final long elapsedNanos;
        public Fix(double latitude, double longitude, long elapsedNanos) {
            this.latitude = latitude; this.longitude = longitude; this.elapsedNanos = elapsedNanos;
        }
    }
}
