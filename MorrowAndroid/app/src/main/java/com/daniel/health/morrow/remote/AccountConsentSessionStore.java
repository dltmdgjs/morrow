package com.daniel.health.morrow.remote;

import java.util.Objects;

/** Tokens are session-scoped; optional dining decisions survive logout in a separate store. */
final class AccountConsentSessionStore implements SessionStore {
    private final SessionStore sessions;
    private final DiningConsentStore consents;
    // Even an unavailable underlying erasure must detach credentials from this live wrapper.
    private boolean detached;
    private boolean lastClearPersistent = true;

    AccountConsentSessionStore(SessionStore sessions, DiningConsentStore consents) {
        this.sessions = Objects.requireNonNull(sessions);
        this.consents = Objects.requireNonNull(consents);
        SessionSnapshot existing = sessions.current();
        if (existing == null) return;
        if (!validForMigration(existing)) { clear(); return; }
        try {
            DiningConsentStore.Decisions decisions = consents.read(existing.memberId);
            if (decisions == null) {
                // Only an already authenticated, encrypted session can seed a missing ledger.
                decisions = decisions(existing);
                consents.write(existing.memberId, decisions);
            }
            if (existing.menuComparisonConsentVersion != decisions.menuComparisonVersion
                    || existing.mealGuidanceConsentVersion != decisions.mealGuidanceVersion)
                sessions.replace(withDecisions(existing, decisions));
        } catch (RuntimeException unavailable) {
            clear();
        }
    }

    @Override public synchronized SessionSnapshot current() {
        return detached ? null : sessions.current();
    }

    @Override public synchronized void replace(SessionSnapshot next) {
        Objects.requireNonNull(next);
        SessionSnapshot latest = current();
        try {
            DiningConsentStore.Decisions restored;
            if (latest != null && latest.sameSession(next)) restored = decisions(latest);
            else {
                // Authentication responses and caller-provided snapshots never grant consent.
                restored = consents.read(next.memberId);
                if (restored == null) restored = DiningConsentStore.Decisions.NONE;
            }
            sessions.replace(withDecisions(next, restored));
            detached = false;
            lastClearPersistent = true;
        } catch (RuntimeException unavailable) {
            clear();
            throw new IllegalStateException("Account consent persistence unavailable");
        }
    }

    @Override public synchronized boolean replaceIfCurrent(SessionSnapshot expected, SessionSnapshot next) {
        SessionSnapshot latest = current();
        if (latest == null || !latest.sameTokens(expected) || !latest.sameSession(next)) return false;
        try {
            return sessions.replaceIfCurrent(latest, withDecisions(next, decisions(latest)));
        } catch (RuntimeException unavailable) {
            clear();
            throw new IllegalStateException("Account consent persistence unavailable");
        }
    }

    @Override public synchronized boolean replacePreservingMenuComparisonConsent(
            SessionSnapshot expected, SessionSnapshot next) {
        return replaceIfCurrent(expected, next);
    }

    @Override public synchronized boolean updateMenuComparisonConsent(SessionSnapshot expected, int version) {
        return updateConsent(expected, version, true);
    }

    @Override public synchronized boolean updateMealGuidanceConsent(SessionSnapshot expected, int version) {
        return updateConsent(expected, version, false);
    }

    private boolean updateConsent(SessionSnapshot expected, int version, boolean manual) {
        SessionSnapshot latest = current();
        if (latest == null || !latest.sameSession(expected)
                || latest.refreshExpiresAt <= System.currentTimeMillis()) return false;
        final SessionSnapshot changed;
        try {
            changed = manual ? latest.withMenuComparisonConsent(version)
                    : latest.withMealGuidanceConsent(version);
            // Persist the durable decision before exposing it to any request/session snapshot.
            consents.write(latest.memberId, decisions(changed));
        } catch (RuntimeException unavailable) {
            // A durable write already performs fail-closed recovery. Never retry that failure.
            clear();
            return false;
        }
        try {
            sessions.replace(changed);
            return true;
        } catch (RuntimeException unavailable) {
            int currentVersion = manual ? HealthGateway.MENU_COMPARISON_CONSENT_VERSION
                    : HealthGateway.MEAL_GUIDANCE_CONSENT_VERSION;
            if (version == currentVersion) {
                try {
                    // A grant reported as failed must not become active on the next login.
                    // A failed rollback itself becomes authoritative NONE in the durable adapter.
                    consents.write(latest.memberId, decisions(latest));
                } catch (RuntimeException rollbackUnavailable) { /* Detach below in every case. */ }
            }
            // A persisted decline/withdrawal remains effective even if token persistence failed.
            clear();
            return false;
        }
    }

    @Override public synchronized boolean clearIfCurrent(SessionSnapshot expected) {
        SessionSnapshot latest = current();
        if (latest == null || !latest.sameTokens(expected)) return false;
        clear();
        return true;
    }

    @Override public synchronized SessionSnapshot clear() {
        SessionSnapshot previous = current();
        detached = true;
        try {
            // Never remove account choices, including remembered declines and withdrawals.
            sessions.clear();
            lastClearPersistent = sessions.lastClearWasPersistent();
        } catch (RuntimeException unavailable) {
            lastClearPersistent = false;
        }
        return previous;
    }

    @Override public synchronized boolean lastClearWasPersistent() { return lastClearPersistent; }

    private static DiningConsentStore.Decisions decisions(SessionSnapshot snapshot) {
        return new DiningConsentStore.Decisions(snapshot.menuComparisonConsentVersion,
                snapshot.mealGuidanceConsentVersion);
    }

    private static SessionSnapshot withDecisions(SessionSnapshot snapshot, DiningConsentStore.Decisions decisions) {
        return snapshot.withMenuComparisonConsent(decisions.menuComparisonVersion)
                .withMealGuidanceConsent(decisions.mealGuidanceVersion);
    }

    private static boolean validForMigration(SessionSnapshot snapshot) {
        return snapshot.memberId > 0 && snapshot.sessionKey != null && !snapshot.sessionKey.isEmpty()
                && snapshot.accessToken != null && snapshot.refreshToken != null && snapshot.member != null
                && snapshot.refreshExpiresAt > System.currentTimeMillis();
    }
}
