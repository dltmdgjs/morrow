package com.daniel.health.morrow.remote;

import com.google.gson.JsonObject;
import java.time.Instant;
import org.junit.Test;
import static org.junit.Assert.*;

/** Synthetic in-memory snapshots only. No Android preferences, actual accounts or network. */
public final class MenuComparisonConsentStoreTest {
    @Test public void delayedRefreshCannotRestoreWithdrawnPermission() {
        MemoryStore store = new MemoryStore();
        SessionSnapshot before = snapshot(17, "one").withMenuComparisonConsent(1);
        store.replace(before);
        SessionSnapshot delayedRotation = SessionSnapshot.validate(response(17, "two"), before);
        assertTrue(store.updateMenuComparisonConsent(before, -1));
        assertTrue(store.replacePreservingMenuComparisonConsent(before, delayedRotation));
        assertEquals("fixture-access-two", store.current().accessToken);
        assertEquals(-1, store.current().menuComparisonConsentVersion);
    }

    @Test public void delayedRefreshDoesNotEraseExplicitAgreement() {
        MemoryStore store = new MemoryStore(); SessionSnapshot before = snapshot(17, "one"); store.replace(before);
        SessionSnapshot delayedRotation = SessionSnapshot.validate(response(17, "two"), before);
        assertTrue(store.updateMenuComparisonConsent(before, 1));
        assertTrue(store.replacePreservingMenuComparisonConsent(before, delayedRotation));
        assertEquals(1, store.current().menuComparisonConsentVersion);
    }

    @Test public void delayedProfileWriteCannotRestoreWithdrawnPermission() {
        MemoryStore store = new MemoryStore();
        SessionSnapshot before = snapshot(17, "one").withMenuComparisonConsent(1); store.replace(before);
        JsonObject profile = before.member.deepCopy(); profile.addProperty("name", "수정한 이름");
        SessionSnapshot delayedProfile = before.withMember(profile);
        assertTrue(store.updateMenuComparisonConsent(before, -1));
        assertTrue(store.replacePreservingMenuComparisonConsent(before, delayedProfile));
        assertEquals("수정한 이름", store.current().member.get("name").getAsString());
        assertEquals(-1, store.current().menuComparisonConsentVersion);
    }

    @Test public void delayedUnaskedSnapshotsCannotEraseTheRecordedDecline() {
        MemoryStore store = new MemoryStore(); SessionSnapshot before = snapshot(17, "one"); store.replace(before);
        SessionSnapshot delayedRotation = SessionSnapshot.validate(response(17, "two"), before);
        JsonObject profile = before.member.deepCopy(); profile.addProperty("name", "수정한 이름");
        SessionSnapshot delayedProfile = before.withMember(profile);
        assertTrue(store.updateMenuComparisonConsent(before, -1));
        assertTrue(store.replacePreservingMenuComparisonConsent(before, delayedProfile));
        assertEquals(-1, store.current().menuComparisonConsentVersion);
        assertTrue(store.replacePreservingMenuComparisonConsent(before, delayedRotation));
        assertEquals(-1, store.current().menuComparisonConsentVersion);
        assertEquals("fixture-access-two", store.current().accessToken);
    }

    @Test public void permissionUpdateUsesLatestTokensWithinTheSameSession() {
        MemoryStore store = new MemoryStore(); SessionSnapshot before = snapshot(17, "one"); store.replace(before);
        SessionSnapshot rotated = SessionSnapshot.validate(response(17, "two"), before);
        store.replacePreservingMenuComparisonConsent(before, rotated);
        assertTrue(store.updateMenuComparisonConsent(before, 1));
        assertEquals("fixture-refresh-two", store.current().refreshToken);
        assertEquals(1, store.current().menuComparisonConsentVersion);
    }

    @Test public void anOldLoginCannotChangeTheNewAccountsPermission() {
        MemoryStore store = new MemoryStore(); SessionSnapshot before = snapshot(17, "one"); store.replace(before);
        SessionSnapshot sameMemberNewLogin = snapshot(17, "two"); store.replace(sameMemberNewLogin);
        assertFalse(store.updateMenuComparisonConsent(before, 1));
        assertFalse(store.updateMenuComparisonConsent(before, -1));
        assertFalse(store.replacePreservingMenuComparisonConsent(before, before.withMember(before.member)));
        assertEquals(0, store.current().menuComparisonConsentVersion);
        store.replace(snapshot(18, "other"));
        assertFalse(store.updateMenuComparisonConsent(before, 1));
        assertFalse(store.updateMenuComparisonConsent(before, -1));
        assertEquals(18, store.current().memberId);
    }

    @Test public void permissionPersistenceFailureClearsTheRestorableSession() {
        MemoryStore store = new MemoryStore();
        SessionSnapshot before = snapshot(17, "one").withMenuComparisonConsent(1); store.replace(before);
        store.failNextWrite = true;
        assertFalse(store.updateMenuComparisonConsent(before, -1));
        assertNull(store.current());
        store.replace(snapshot(17, "decline")); store.failNextWrite = true;
        assertFalse(store.updateMenuComparisonConsent(store.current(), -1));
        assertNull(store.current());
        store.replace(snapshot(17, "new")); store.failNextWrite = true;
        assertFalse(store.updateMenuComparisonConsent(store.current(), 1));
        assertNull(store.current());
    }

    private static SessionSnapshot snapshot(long id, String suffix) { return SessionSnapshot.validate(response(id, suffix), null); }
    private static JsonObject response(long id, String suffix) {
        JsonObject member = new JsonObject(); member.addProperty("id", id); member.addProperty("profileCompleted", false);
        JsonObject response = new JsonObject(); response.add("member", member);
        response.addProperty("accessToken", "fixture-access-" + suffix); response.addProperty("refreshToken", "fixture-refresh-" + suffix);
        response.addProperty("accessTokenExpiresAt", Instant.now().plusSeconds(300).toString());
        response.addProperty("refreshTokenExpiresAt", Instant.now().plusSeconds(600).toString()); return response;
    }
    private static final class MemoryStore implements SessionStore {
        private SessionSnapshot value;
        boolean failNextWrite;
        @Override public synchronized SessionSnapshot current() { return value; }
        @Override public synchronized void replace(SessionSnapshot next) {
            if (failNextWrite) { failNextWrite = false; throw new IllegalStateException("Synthetic persistence failure"); }
            value = next;
        }
        @Override public synchronized boolean replaceIfCurrent(SessionSnapshot expected, SessionSnapshot next) {
            if (value == null || !value.sameTokens(expected)) return false;
            value = next; return true;
        }
        @Override public synchronized boolean clearIfCurrent(SessionSnapshot expected) {
            if (value == null || !value.sameTokens(expected)) return false;
            clear(); return true;
        }
        @Override public synchronized SessionSnapshot clear() { SessionSnapshot previous = value; value = null; return previous; }
    }
}
