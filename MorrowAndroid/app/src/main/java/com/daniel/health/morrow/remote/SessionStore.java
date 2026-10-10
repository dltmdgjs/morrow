package com.daniel.health.morrow.remote;

interface SessionStore {
    SessionSnapshot current();
    void replace(SessionSnapshot next);
    boolean replaceIfCurrent(SessionSnapshot expected, SessionSnapshot next);
    /** Refresh/profile writes must not restore a consent value captured before a withdrawal. */
    default boolean replacePreservingMenuComparisonConsent(SessionSnapshot expected, SessionSnapshot next) {
        synchronized (this) {
            SessionSnapshot latest = current();
            if (latest == null || !latest.sameTokens(expected) || !latest.sameSession(next)) return false;
            return replaceIfCurrent(latest, next.withMenuComparisonConsent(latest.menuComparisonConsentVersion)
                    .withMealGuidanceConsent(latest.mealGuidanceConsentVersion));
        }
    }
    /** Automatic meal guidance is a separate purpose, never granted by manual menu comparison. */
    default boolean updateMealGuidanceConsent(SessionSnapshot expected, int version) {
        synchronized (this) {
            SessionSnapshot latest = current();
            if (latest == null || !latest.sameSession(expected)
                    || latest.refreshExpiresAt <= System.currentTimeMillis()) return false;
            try {
                replace(latest.withMealGuidanceConsent(version));
                return true;
            } catch (RuntimeException unavailable) {
                clear();
                return false;
            }
        }
    }
    /** Account/session-scoped, synchronous permission update. A failed write fails closed. */
    default boolean updateMenuComparisonConsent(SessionSnapshot expected, int version) {
        synchronized (this) {
            SessionSnapshot latest = current();
            if (latest == null || !latest.sameSession(expected)
                    || latest.refreshExpiresAt <= System.currentTimeMillis()) return false;
            try {
                replace(latest.withMenuComparisonConsent(version));
                return true;
            } catch (RuntimeException unavailable) {
                // A failed withdrawal must not leave a restorable granted session behind.
                clear();
                return false;
            }
        }
    }
    boolean clearIfCurrent(SessionSnapshot expected);
    SessionSnapshot clear();
    default boolean lastClearWasPersistent() { return true; }
}
