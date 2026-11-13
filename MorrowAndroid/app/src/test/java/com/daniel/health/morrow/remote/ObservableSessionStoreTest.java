package com.daniel.health.morrow.remote;

import com.google.gson.JsonObject;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;
import static org.junit.Assert.*;

/** In-memory session boundaries only. No Android preferences, gateway, network or credentials. */
public final class ObservableSessionStoreTest {
    @Test public void readsDoNotEmitButSuccessfulReplacementAndClearExposeTheLatestState() {
        Memory delegate = new Memory(); AtomicInteger changes = new AtomicInteger();
        ObservableSessionStore observed = new ObservableSessionStore(delegate, changes::incrementAndGet);
        assertNull(observed.current()); assertEquals(0, changes.get());
        SessionSnapshot first = session("first", 17);
        observed.replace(first);
        assertSame(first, observed.current()); assertEquals(1, changes.get());
        assertSame(first, observed.clear()); assertNull(observed.current()); assertEquals(2, changes.get());
    }

    @Test public void rejectedCompareAndSetNeverReplacesAnotherAccountsSession() {
        Memory delegate = new Memory(); delegate.value = session("current", 17);
        AtomicInteger changes = new AtomicInteger();
        ObservableSessionStore observed = new ObservableSessionStore(delegate, changes::incrementAndGet);
        SessionSnapshot current = observed.current();
        assertFalse(observed.replaceIfCurrent(session("old", 18), session("old", 18)));
        assertSame(current, observed.current());
        assertFalse(observed.clearIfCurrent(session("old", 18)));
        assertSame(current, observed.current());
    }

    @Test public void sameAccountRefreshIsForwardedAndObserversSeeTheNewSnapshot() {
        Memory delegate = new Memory(); SessionSnapshot first = session("stable", 17); delegate.value = first;
        AtomicInteger changes = new AtomicInteger();
        ObservableSessionStore observed = new ObservableSessionStore(delegate, changes::incrementAndGet);
        SessionSnapshot refreshed = session("stable", 17);
        assertTrue(observed.replaceIfCurrent(first, refreshed));
        assertSame(refreshed, observed.current()); assertEquals(1, changes.get());
        SessionSnapshot next = session("stable", 17);
        assertTrue(observed.replacePreservingMenuComparisonConsent(refreshed, next));
        assertEquals(2, changes.get()); assertTrue(next.sameSession(observed.current()));
    }

    @Test public void replacingAnAccountOrReloggingTheSameAccountEmitsANewSessionScope() {
        Memory delegate = new Memory(); AtomicInteger changes = new AtomicInteger();
        ObservableSessionStore observed = new ObservableSessionStore(delegate, changes::incrementAndGet);
        SessionSnapshot first = session("first-login", 17); observed.replace(first);
        SessionSnapshot second = session("second-login", 17); observed.replace(second);
        assertFalse(first.sameSession(observed.current())); assertSame(second, observed.current());
        SessionSnapshot another = session("another-account", 18); observed.replace(another);
        assertFalse(second.sameSession(observed.current())); assertSame(another, observed.current());
        assertEquals(3, changes.get());
    }

    @Test public void consentChangesAndClearsNotifyAndErasurePersistenceIsForwarded() {
        Memory delegate = new Memory(); delegate.value = session("stable", 17);
        AtomicInteger changes = new AtomicInteger();
        ObservableSessionStore observed = new ObservableSessionStore(delegate, changes::incrementAndGet);
        assertTrue(observed.updateMenuComparisonConsent(delegate.value, -1));
        assertEquals(-1, observed.current().menuComparisonConsentVersion);
        assertTrue(observed.updateMealGuidanceConsent(delegate.value, -1));
        assertEquals(-1, observed.current().mealGuidanceConsentVersion); assertEquals(2, changes.get());
        assertTrue(observed.clearIfCurrent(delegate.value)); assertNull(observed.current());
        assertEquals(3, changes.get()); delegate.clearPersistent = false;
        assertFalse(observed.lastClearWasPersistent());
    }

    @Test public void failedReplacementThatInternallyDetachesStillNotifiesObservers() {
        Memory delegate = new Memory(); delegate.value = session("stable", 17); delegate.failReplace = true;
        AtomicInteger changes = new AtomicInteger();
        ObservableSessionStore observed = new ObservableSessionStore(delegate, changes::incrementAndGet);
        fails(() -> observed.replace(session("new-login", 17)));
        assertNull(observed.current()); assertTrue("Fail-closed detachment must cancel old reminders", changes.get() > 0);
    }

    @Test public void failedRefreshThatInternallyDetachesStillNotifiesObservers() {
        for (boolean preserve : new boolean[]{false, true}) {
            Memory delegate = new Memory(); SessionSnapshot first = session("stable", 17);
            delegate.value = first; delegate.failCompare = true; AtomicInteger changes = new AtomicInteger();
            ObservableSessionStore observed = new ObservableSessionStore(delegate, changes::incrementAndGet);
            if (preserve) fails(() -> observed.replacePreservingMenuComparisonConsent(first, session("stable", 17)));
            else fails(() -> observed.replaceIfCurrent(first, session("stable", 17)));
            assertNull(observed.current()); assertTrue("Rejected persistence may still have erased the session", changes.get() > 0);
        }
    }

    @Test public void failedConditionalClearThatAlreadyDetachedStillNotifiesObservers() {
        Memory delegate = new Memory(); SessionSnapshot first = session("stable", 17);
        delegate.value = first; delegate.failClear = true; AtomicInteger changes = new AtomicInteger();
        ObservableSessionStore observed = new ObservableSessionStore(delegate, changes::incrementAndGet);
        fails(() -> observed.clearIfCurrent(first));
        assertNull(observed.current()); assertTrue(changes.get() > 0);
    }

    private static SessionSnapshot session(String key, long memberId) {
        JsonObject member = new JsonObject(); member.addProperty("id", memberId); member.addProperty("profileCompleted", true);
        return new SessionSnapshot(key, memberId, "synthetic-access", "synthetic-refresh",
                System.currentTimeMillis() + 60_000, System.currentTimeMillis() + 600_000, member);
    }

    private static void fails(Runnable action) {
        try { action.run(); fail("Synthetic persistence failure was not propagated"); }
        catch (IllegalStateException expected) { }
    }

    private static final class Memory implements SessionStore {
        SessionSnapshot value;
        boolean failReplace, failCompare, failClear, clearPersistent = true;
        public SessionSnapshot current() { return value; }
        public void replace(SessionSnapshot next) {
            if (failReplace) { value = null; throw new IllegalStateException("Synthetic detached replacement"); }
            value = next;
        }
        public boolean replaceIfCurrent(SessionSnapshot expected, SessionSnapshot next) {
            if (value == null || !value.sameTokens(expected) || !value.sameSession(next)) return false;
            if (failCompare) { value = null; throw new IllegalStateException("Synthetic detached refresh"); }
            value = next; return true;
        }
        public boolean clearIfCurrent(SessionSnapshot expected) {
            if (value == null || !value.sameTokens(expected)) return false;
            value = null;
            if (failClear) throw new IllegalStateException("Synthetic detached clear");
            return true;
        }
        public SessionSnapshot clear() { SessionSnapshot previous = value; value = null; return previous; }
        public boolean lastClearWasPersistent() { return clearPersistent; }
    }
}
