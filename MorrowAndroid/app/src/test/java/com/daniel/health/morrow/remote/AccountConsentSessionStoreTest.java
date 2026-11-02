package com.daniel.health.morrow.remote;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import org.junit.Test;
import static org.junit.Assert.*;

/** Synthetic account/session decisions only. No Android storage, device data, network or DB. */
public final class AccountConsentSessionStoreTest {
    @Test public void unknownPurposeVersionsBecomeUnaskedIndependently() {
        assertDecisions(new DiningConsentStore.Decisions(27, 2), 0, 2);
        assertDecisions(new DiningConsentStore.Decisions(1, 1), 1, 0);
        assertDecisions(new DiningConsentStore.Decisions(-1, -1), -1, -1);
        assertDecisions(DiningConsentStore.Decisions.NONE, 0, 0);
    }

    @Test public void newAuthenticationCannotSupplyConsentWhenTheAccountHasNoLedger() {
        MemorySessions tokens = new MemorySessions(); MemoryConsents decisions = new MemoryConsents();
        AccountConsentSessionStore store = new AccountConsentSessionStore(tokens, decisions);
        SessionSnapshot login = snapshot(17, "new").withMenuComparisonConsent(1).withMealGuidanceConsent(2);
        store.replace(login);
        assertSnapshot(store.current(), 17, 0, 0);
        assertEquals(login.sessionKey, store.current().sessionKey);
        assertEquals(0, decisions.writes);
        assertNull(decisions.read(17));
    }

    @Test public void validExistingSessionMigratesItsChoicesWithoutRewritingTokens() {
        MemorySessions tokens = new MemorySessions(); MemoryConsents decisions = new MemoryConsents();
        SessionSnapshot existing = snapshot(17, "existing").withMenuComparisonConsent(1).withMealGuidanceConsent(-1);
        tokens.replace(existing); int tokenWrites = tokens.writes;
        AccountConsentSessionStore store = new AccountConsentSessionStore(tokens, decisions);
        assertSame(existing, store.current());
        assertDecisions(decisions.read(17), 1, -1);
        assertEquals(1, decisions.writes);
        assertEquals("Migrating choices must not rotate or rewrite an unchanged token payload", tokenWrites, tokens.writes);
        new AccountConsentSessionStore(tokens, decisions);
        assertEquals(1, decisions.writes);
    }

    @Test public void existingUnaskedSessionSeedsAnAuthoritativeUnaskedDecision() {
        MemorySessions tokens = new MemorySessions(); MemoryConsents decisions = new MemoryConsents();
        tokens.replace(snapshot(17, "unasked"));
        AccountConsentSessionStore store = new AccountConsentSessionStore(tokens, decisions);
        assertDecisions(decisions.read(17), 0, 0);
        assertSnapshot(store.current(), 17, 0, 0);
        assertEquals(1, decisions.writes);
    }

    @Test public void anExistingLedgerOverridesLegacySessionChoicesWithoutChangingIdentity() {
        MemorySessions tokens = new MemorySessions(); MemoryConsents decisions = new MemoryConsents();
        SessionSnapshot legacy = snapshot(17, "legacy").withMenuComparisonConsent(1).withMealGuidanceConsent(-1);
        tokens.replace(legacy); decisions.entries.put(17L, new DiningConsentStore.Decisions(-1, 2));
        AccountConsentSessionStore store = new AccountConsentSessionStore(tokens, decisions);
        assertSnapshot(store.current(), 17, -1, 2);
        assertEquals(legacy.sessionKey, store.current().sessionKey);
        assertEquals(legacy.accessToken, store.current().accessToken);
        assertEquals(legacy.refreshToken, store.current().refreshToken);
        assertEquals(0, decisions.writes);
    }

    @Test public void corruptLedgerIsAuthoritativeUnaskedAndCannotReimportAnOldGrant() {
        MemorySessions tokens = new MemorySessions(); MemoryConsents decisions = new MemoryConsents();
        tokens.replace(snapshot(17, "legacy-grant").withMenuComparisonConsent(1).withMealGuidanceConsent(2));
        decisions.entries.put(17L, DiningConsentStore.Decisions.NONE);
        AccountConsentSessionStore store = new AccountConsentSessionStore(tokens, decisions);
        assertSnapshot(store.current(), 17, 0, 0);
        assertEquals(0, decisions.writes);
        store.clear(); store.replace(snapshot(17, "after-corruption"));
        assertSnapshot(store.current(), 17, 0, 0);
    }

    @Test public void expiredExistingSessionNeverSeedsTheLedger() {
        MemorySessions tokens = new MemorySessions(); MemoryConsents decisions = new MemoryConsents();
        SessionSnapshot current = snapshot(17, "expired").withMenuComparisonConsent(1);
        JsonObject serialized = new Gson().toJsonTree(current).getAsJsonObject();
        serialized.addProperty("refreshExpiresAt", System.currentTimeMillis() - 1);
        tokens.replace(new Gson().fromJson(serialized, SessionSnapshot.class));
        AccountConsentSessionStore store = new AccountConsentSessionStore(tokens, decisions);
        assertNull(store.current()); assertNull(tokens.current());
        assertNull(decisions.read(17)); assertEquals(0, decisions.writes);
    }

    @Test public void grantedPurposesSurviveLogoutNewLoginAndStoreReconstruction() {
        MemorySessions tokens = new MemorySessions(); MemoryConsents decisions = new MemoryConsents();
        AccountConsentSessionStore store = new AccountConsentSessionStore(tokens, decisions);
        SessionSnapshot first = snapshot(17, "first"); store.replace(first);
        assertTrue(store.updateMenuComparisonConsent(first, 1));
        assertTrue(store.updateMealGuidanceConsent(first, 2));
        assertNotNull(store.clear()); assertNull(store.current());
        assertDecisions(decisions.read(17), 1, 2);
        SessionSnapshot second = snapshot(17, "second"); store.replace(second);
        assertNotEquals(first.sessionKey, store.current().sessionKey);
        assertEquals(second.sessionKey, store.current().sessionKey);
        assertSnapshot(store.current(), 17, 1, 2);
        AccountConsentSessionStore recreated = new AccountConsentSessionStore(tokens, decisions);
        assertSnapshot(recreated.current(), 17, 1, 2);
        assertEquals(second.sessionKey, recreated.current().sessionKey);
        assertEquals(2, decisions.writes);
    }

    @Test public void declinesAndWithdrawalsSurviveLogoutAndCannotAuthorizeNewLogin() {
        MemorySessions tokens = new MemorySessions(); MemoryConsents decisions = new MemoryConsents();
        AccountConsentSessionStore store = new AccountConsentSessionStore(tokens, decisions);
        SessionSnapshot first = snapshot(17, "first"); store.replace(first);
        assertTrue(store.updateMenuComparisonConsent(first, -1));
        assertTrue(store.updateMealGuidanceConsent(first, 2));
        assertTrue(store.updateMealGuidanceConsent(first, -1));
        assertTrue(store.clearIfCurrent(store.current()));
        store.replace(snapshot(17, "second"));
        assertSnapshot(store.current(), 17, -1, -1);
        assertDecisions(decisions.read(17), -1, -1);
    }

    @Test public void accountsRestoreOnlyTheirOwnIndependentPurposeChoices() {
        MemorySessions tokens = new MemorySessions(); MemoryConsents decisions = new MemoryConsents();
        AccountConsentSessionStore store = new AccountConsentSessionStore(tokens, decisions);
        SessionSnapshot first = snapshot(17, "first"); store.replace(first);
        assertTrue(store.updateMenuComparisonConsent(first, 1));
        assertTrue(store.updateMealGuidanceConsent(first, -1));
        store.clear();
        SessionSnapshot other = snapshot(23, "other"); store.replace(other);
        assertSnapshot(store.current(), 23, 0, 0);
        assertTrue(store.updateMenuComparisonConsent(other, -1));
        assertTrue(store.updateMealGuidanceConsent(other, 2));
        store.clear(); store.replace(snapshot(17, "first-again"));
        assertSnapshot(store.current(), 17, 1, -1);
        store.clear(); store.replace(snapshot(23, "other-again"));
        assertSnapshot(store.current(), 23, -1, 2);
    }

    @Test public void independentOriginAdaptersDoNotShareEvenTheSameMemberId() {
        MemoryConsents firstOrigin = new MemoryConsents(), secondOrigin = new MemoryConsents();
        AccountConsentSessionStore first = new AccountConsentSessionStore(new MemorySessions(), firstOrigin);
        SessionSnapshot login = snapshot(17, "first-origin"); first.replace(login);
        assertTrue(first.updateMenuComparisonConsent(login, 1)); first.clear();
        AccountConsentSessionStore other = new AccountConsentSessionStore(new MemorySessions(), secondOrigin);
        other.replace(snapshot(17, "second-origin"));
        assertSnapshot(other.current(), 17, 0, 0);
        first.replace(snapshot(17, "first-origin-again"));
        assertSnapshot(first.current(), 17, 1, 0);
    }

    @Test public void staleSameAccountAndOtherAccountSessionsCannotChangeDecisions() {
        MemorySessions tokens = new MemorySessions(); MemoryConsents decisions = new MemoryConsents();
        AccountConsentSessionStore store = new AccountConsentSessionStore(tokens, decisions);
        SessionSnapshot before = snapshot(17, "before"); store.replace(before);
        assertTrue(store.updateMenuComparisonConsent(before, 1));
        store.clear(); store.replace(snapshot(17, "new-login"));
        int writes = decisions.writes;
        assertFalse(store.updateMenuComparisonConsent(before, -1));
        assertFalse(store.updateMealGuidanceConsent(before, 2));
        assertFalse(store.clearIfCurrent(before));
        assertFalse(store.replaceIfCurrent(before, before));
        store.replace(snapshot(23, "different-account"));
        assertFalse(store.updateMenuComparisonConsent(before, 1));
        assertFalse(store.updateMealGuidanceConsent(before, 2));
        assertEquals(writes, decisions.writes);
        assertSnapshot(store.current(), 23, 0, 0);
    }

    @Test public void delayedProfileAndRefreshPreserveTheLatestWithdrawalWithoutLedgerWrites() {
        MemorySessions tokens = new MemorySessions(); MemoryConsents decisions = new MemoryConsents();
        AccountConsentSessionStore store = new AccountConsentSessionStore(tokens, decisions);
        SessionSnapshot initial = snapshot(17, "before"); store.replace(initial);
        assertTrue(store.updateMenuComparisonConsent(initial, 1));
        assertTrue(store.updateMealGuidanceConsent(initial, 2));
        SessionSnapshot granted = store.current();
        JsonObject member = granted.member.deepCopy(); member.addProperty("name", "변경한 이름");
        SessionSnapshot delayedProfile = granted.withMember(member);
        SessionSnapshot delayedRefresh = SessionSnapshot.validate(response(17, "rotated"), granted);
        assertTrue(store.updateMenuComparisonConsent(granted, -1));
        assertTrue(store.updateMealGuidanceConsent(granted, -1)); int writes = decisions.writes;
        assertTrue(store.replacePreservingMenuComparisonConsent(granted, delayedProfile));
        assertEquals("변경한 이름", store.current().member.get("name").getAsString());
        assertSnapshot(store.current(), 17, -1, -1);
        assertTrue(store.replaceIfCurrent(granted, delayedRefresh));
        assertEquals("fixture-refresh-rotated", store.current().refreshToken);
        assertSnapshot(store.current(), 17, -1, -1);
        assertEquals(writes, decisions.writes);
        assertDecisions(decisions.read(17), -1, -1);
    }

    @Test public void ordinarySameSessionReplaceCannotOverwriteTheLatestChoicesWithOldSnapshot() {
        MemorySessions tokens = new MemorySessions(); MemoryConsents decisions = new MemoryConsents();
        AccountConsentSessionStore store = new AccountConsentSessionStore(tokens, decisions);
        SessionSnapshot unasked = snapshot(17, "before"); store.replace(unasked);
        assertTrue(store.updateMenuComparisonConsent(unasked, -1));
        assertTrue(store.updateMealGuidanceConsent(unasked, 2)); int writes = decisions.writes;
        store.replace(unasked.withMember(unasked.member));
        assertSnapshot(store.current(), 17, -1, 2);
        assertEquals(writes, decisions.writes);
    }

    @Test public void consentUpdateUsesTheLatestTokensAfterARefreshWithinTheSameSession() {
        MemorySessions tokens = new MemorySessions(); MemoryConsents decisions = new MemoryConsents();
        AccountConsentSessionStore store = new AccountConsentSessionStore(tokens, decisions);
        SessionSnapshot initial = snapshot(17, "before"); store.replace(initial);
        assertTrue(store.replaceIfCurrent(initial, SessionSnapshot.validate(response(17, "rotated"), initial)));
        assertTrue(store.updateMenuComparisonConsent(initial, 1));
        assertTrue(store.updateMealGuidanceConsent(initial, 2));
        assertEquals("fixture-refresh-rotated", store.current().refreshToken);
        assertSnapshot(store.current(), 17, 1, 2);
    }

    @Test public void failedDurableWithdrawalClearsSessionAndCannotRestoreTheOlderGrant() {
        MemorySessions tokens = new MemorySessions(); MemoryConsents decisions = new MemoryConsents();
        AccountConsentSessionStore store = new AccountConsentSessionStore(tokens, decisions);
        SessionSnapshot initial = snapshot(17, "before"); store.replace(initial);
        assertTrue(store.updateMenuComparisonConsent(initial, 1));
        decisions.failWriteClosed = true;
        assertFalse(store.updateMenuComparisonConsent(initial, -1));
        assertNull(store.current()); assertNull(tokens.current());
        assertEquals(1, decisions.failedCiphertextErasures);
        store.replace(snapshot(17, "after-failure"));
        assertSnapshot(store.current(), 17, 0, 0);
    }

    @Test public void failedSessionWriteAfterDurableWithdrawalRetainsTheWithdrawalForNextLogin() {
        MemorySessions tokens = new MemorySessions(); MemoryConsents decisions = new MemoryConsents();
        AccountConsentSessionStore store = new AccountConsentSessionStore(tokens, decisions);
        SessionSnapshot initial = snapshot(17, "before"); store.replace(initial);
        assertTrue(store.updateMealGuidanceConsent(initial, 2));
        tokens.failWrite = true;
        assertFalse(store.updateMealGuidanceConsent(initial, -1));
        assertNull(store.current()); assertNull(tokens.current());
        assertDecisions(decisions.read(17), 0, -1);
        store.replace(snapshot(17, "after-failure"));
        assertSnapshot(store.current(), 17, 0, -1);
    }

    @Test public void failedSessionWriteRollsBackNewManualGrantButKeepsTheOtherPurpose() {
        MemorySessions tokens = new MemorySessions(); MemoryConsents decisions = new MemoryConsents();
        AccountConsentSessionStore store = new AccountConsentSessionStore(tokens, decisions);
        SessionSnapshot initial = snapshot(17, "before"); store.replace(initial);
        assertTrue(store.updateMenuComparisonConsent(initial, -1));
        assertTrue(store.updateMealGuidanceConsent(initial, 2));
        int beforeWrites = decisions.writes;
        tokens.failWrite = true;
        assertFalse(store.updateMenuComparisonConsent(initial, 1));
        assertNull(store.current()); assertNull(tokens.current());
        assertEquals("The successful ledger grant needs one compensating rollback", beforeWrites + 2, decisions.writes);
        assertDecisions(decisions.read(17), -1, 2);
        store.replace(snapshot(17, "after-failure"));
        assertSnapshot(store.current(), 17, -1, 2);
        assertSnapshot(new AccountConsentSessionStore(tokens, decisions).current(), 17, -1, 2);
    }

    @Test public void failedSessionWriteRollsBackNewGuidanceGrantButKeepsManualChoice() {
        MemorySessions tokens = new MemorySessions(); MemoryConsents decisions = new MemoryConsents();
        AccountConsentSessionStore store = new AccountConsentSessionStore(tokens, decisions);
        SessionSnapshot initial = snapshot(17, "before"); store.replace(initial);
        assertTrue(store.updateMenuComparisonConsent(initial, 1));
        assertTrue(store.updateMealGuidanceConsent(initial, -1));
        tokens.failWrite = true;
        assertFalse(store.updateMealGuidanceConsent(initial, 2));
        assertNull(store.current()); assertNull(tokens.current());
        assertDecisions(decisions.read(17), 1, -1);
        store.replace(snapshot(17, "after-failure"));
        assertSnapshot(store.current(), 17, 1, -1);
    }

    @Test public void failedGrantRollbackStaysAuthoritativelyUnaskedAcrossLoginAndReconstruction() {
        MemorySessions tokens = new MemorySessions(); MemoryConsents decisions = new MemoryConsents();
        AccountConsentSessionStore store = new AccountConsentSessionStore(tokens, decisions);
        SessionSnapshot initial = snapshot(17, "before"); store.replace(initial);
        assertTrue(store.updateMenuComparisonConsent(initial, -1));
        assertTrue(store.updateMealGuidanceConsent(initial, 2));
        // Allow the new grant, fail token persistence, then fail the compensating ledger write.
        decisions.failWriteAttempt = decisions.attempts + 2;
        tokens.failWrite = true;
        assertFalse(store.updateMenuComparisonConsent(initial, 1));
        assertNull(store.current()); assertNull(tokens.current());
        assertEquals(1, decisions.failedCiphertextErasures);
        assertSame("Rollback failure must not become a genuinely missing legacy record",
                DiningConsentStore.Decisions.NONE, decisions.read(17));
        tokens.replace(initial.withMenuComparisonConsent(1).withMealGuidanceConsent(2));
        AccountConsentSessionStore recreated = new AccountConsentSessionStore(tokens, decisions);
        assertSnapshot(recreated.current(), 17, 0, 0);
        recreated.clear(); recreated.replace(snapshot(17, "after-failure"));
        assertSnapshot(recreated.current(), 17, 0, 0);
    }

    @Test public void durableGrantWriteFailureIsNeverRetriedAsARollback() {
        MemorySessions tokens = new MemorySessions(); MemoryConsents decisions = new MemoryConsents();
        AccountConsentSessionStore store = new AccountConsentSessionStore(tokens, decisions);
        SessionSnapshot initial = snapshot(17, "before"); store.replace(initial);
        assertTrue(store.updateMenuComparisonConsent(initial, -1));
        int attempts = decisions.attempts;
        decisions.failWriteClosed = true;
        assertFalse(store.updateMenuComparisonConsent(initial, 1));
        assertEquals(attempts + 1, decisions.attempts);
        assertNull(store.current()); assertNull(tokens.current());
        assertSame(DiningConsentStore.Decisions.NONE, decisions.read(17));
    }

    @Test public void migrationAndAuthenticationReadFailuresDetachSessionWithoutChangingOtherAccounts() {
        MemorySessions tokens = new MemorySessions(); MemoryConsents decisions = new MemoryConsents();
        tokens.replace(snapshot(17, "legacy").withMenuComparisonConsent(1));
        decisions.entries.put(23L, new DiningConsentStore.Decisions(-1, 2));
        decisions.failWriteClosed = true;
        AccountConsentSessionStore store = new AccountConsentSessionStore(tokens, decisions);
        assertNull(store.current()); assertNull(tokens.current());
        assertDecisions(decisions.read(23), -1, 2);
        decisions.failRead = true;
        try { store.replace(snapshot(17, "cannot-read")); fail("Unavailable account choices must not expose a session"); }
        catch (IllegalStateException expected) { assertNull(store.current()); assertNull(tokens.current()); }
        assertDecisions(decisions.read(23), -1, 2);
    }

    @Test public void failedUnderlyingLogoutErasureIsReportedAndDetachedInMemory() {
        MemorySessions tokens = new MemorySessions(); MemoryConsents decisions = new MemoryConsents();
        AccountConsentSessionStore store = new AccountConsentSessionStore(tokens, decisions);
        SessionSnapshot initial = snapshot(17, "before"); store.replace(initial);
        assertTrue(store.updateMenuComparisonConsent(initial, -1));
        tokens.failClear = true;
        assertNotNull(store.clear()); assertNull(store.current());
        assertFalse(store.lastClearWasPersistent());
        assertDecisions(decisions.read(17), -1, 0);
    }

    private static void assertDecisions(DiningConsentStore.Decisions decisions, int manual, int guidance) {
        assertNotNull(decisions); assertEquals(manual, decisions.menuComparisonVersion);
        assertEquals(guidance, decisions.mealGuidanceVersion);
    }

    private static void assertSnapshot(SessionSnapshot snapshot, long id, int manual, int guidance) {
        assertNotNull(snapshot); assertEquals(id, snapshot.memberId);
        assertEquals(manual, snapshot.menuComparisonConsentVersion);
        assertEquals(guidance, snapshot.mealGuidanceConsentVersion);
    }

    private static SessionSnapshot snapshot(long id, String suffix) {
        return SessionSnapshot.validate(response(id, suffix), null);
    }

    private static JsonObject response(long id, String suffix) {
        JsonObject member = new JsonObject(); member.addProperty("id", id); member.addProperty("profileCompleted", false);
        JsonObject value = new JsonObject(); value.add("member", member);
        value.addProperty("accessToken", "fixture-access-" + suffix);
        value.addProperty("refreshToken", "fixture-refresh-" + suffix);
        value.addProperty("accessTokenExpiresAt", Instant.now().plusSeconds(300).toString());
        value.addProperty("refreshTokenExpiresAt", Instant.now().plusSeconds(600).toString());
        return value;
    }

    private static final class MemoryConsents implements DiningConsentStore {
        final Map<Long, Decisions> entries = new HashMap<>();
        int writes, attempts, failedCiphertextErasures;
        int failWriteAttempt = -1;
        boolean failRead, failWriteClosed;
        @Override public Decisions read(long memberId) {
            if (failRead) { failRead = false; throw new IllegalStateException("Synthetic read unavailable"); }
            return entries.get(memberId);
        }
        @Override public void write(long memberId, Decisions decisions) {
            attempts++;
            if (failWriteClosed || attempts == failWriteAttempt) {
                failWriteClosed = false; entries.put(memberId, Decisions.NONE); failedCiphertextErasures++;
                throw new IllegalStateException("Synthetic write unavailable after fail-closed erasure");
            }
            entries.put(memberId, decisions); writes++;
        }
    }

    private static final class MemorySessions implements SessionStore {
        SessionSnapshot value;
        int writes;
        boolean failWrite, failClear;
        @Override public SessionSnapshot current() { return value; }
        @Override public void replace(SessionSnapshot next) {
            if (failWrite) { failWrite = false; throw new IllegalStateException("Synthetic token write unavailable"); }
            value = next; writes++;
        }
        @Override public boolean replaceIfCurrent(SessionSnapshot expected, SessionSnapshot next) {
            if (value == null || !value.sameTokens(expected) || !value.sameSession(next)) return false;
            replace(next); return true;
        }
        @Override public boolean clearIfCurrent(SessionSnapshot expected) {
            if (value == null || !value.sameTokens(expected)) return false;
            clear(); return true;
        }
        @Override public SessionSnapshot clear() {
            if (failClear) { failClear = false; throw new IllegalStateException("Synthetic erasure unavailable"); }
            SessionSnapshot previous = value; value = null; return previous;
        }
    }
}
