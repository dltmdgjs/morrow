package com.daniel.health.morrow.remote;

import android.content.Context;
import android.content.SharedPreferences;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.daniel.health.morrow.BuildConfig;
import com.google.gson.JsonObject;
import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

/** Real AndroidKeyStore checks, exclusively in the disposable package with synthetic accounts. */
@RunWith(AndroidJUnit4.class)
public final class AndroidDiningConsentStoreTest {
    private static final String ORIGIN = "https://consent.example.test/";
    private static final String PREFS = "morrow_account_dining_consent_v1";
    private static final long MEMBER = 9021837465123L;
    private Context context;
    private SharedPreferences preferences;
    private AndroidDiningConsentStore ledger;

    @Before public void createOnlyDisposableEncryptedFixtures() {
        Context target = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("com.daniel.health.morrow.e2e", target.getPackageName());
        assertEquals("http://10.0.2.2:18090/", BuildConfig.API_BASE_URL);
        assertFalse(BuildConfig.MAPS_CONFIGURED);
        assertFalse(BuildConfig.GOOGLE_LOGIN_CONFIGURED);
        assertFalse("Never replace an authenticated fixture-package account", target.getSharedPreferences(
                "morrow_remote_session_v1", Context.MODE_PRIVATE).contains("encrypted_session"));
        // Do not assign cleanup targets until the live-package guards have passed.
        context = target;
        preferences = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        assertTrue(preferences.edit().clear().commit());
        ledger = new AndroidDiningConsentStore(context, ORIGIN);
    }

    @After public void removeOnlyDisposableFixtures() {
        if (preferences != null) assertTrue(preferences.edit().clear().commit());
        if (context != null) new AndroidSessionStore(context, ORIGIN).clear();
    }

    @Test public void decisionsSurviveLogoutRecreationAndSessionKeyInvalidation() throws Exception {
        ledger.write(MEMBER, decisions(1, -1));
        AndroidSessionStore session = new AndroidSessionStore(context, ORIGIN);
        session.replace(account(MEMBER));
        assertNotNull(session.current());
        session.clear();
        assertNull(new AndroidSessionStore(context, ORIGIN).current());
        assertDecisions(new AndroidDiningConsentStore(context, ORIGIN).read(MEMBER), 1, -1);

        Method invalidateSessionKey = AndroidSessionStore.class.getDeclaredMethod("invalidateKey");
        invalidateSessionKey.setAccessible(true);
        invalidateSessionKey.invoke(null);
        assertDecisions(new AndroidDiningConsentStore(context, ORIGIN).read(MEMBER), 1, -1);
    }

    @Test public void canonicalHostAndDefaultPortReferToTheSameAccountDecision() {
        ledger.write(MEMBER, decisions(-1, 2));
        assertDecisions(new AndroidDiningConsentStore(context, "https://CONSENT.example.test:443/").read(MEMBER), -1, 2);
    }

    @Test public void accountServerSchemePortAndBasePathRemainIndependent() {
        ledger.write(MEMBER, decisions(1, -1));
        assertNull(ledger.read(MEMBER + 1));
        for (String other : new String[]{"https://other.example.test/", "http://consent.example.test/",
                "https://consent.example.test:8443/", "https://consent.example.test/a/",
                "https://consent.example.test/b/"}) {
            AndroidDiningConsentStore otherLedger = new AndroidDiningConsentStore(context, other);
            assertNull(otherLedger.read(MEMBER));
            otherLedger.write(MEMBER, decisions(-1, 2));
            assertDecisions(otherLedger.read(MEMBER), -1, 2);
            assertDecisions(ledger.read(MEMBER), 1, -1);
        }
        ledger.write(MEMBER + 1, decisions(-1, -1));
        assertDecisions(ledger.read(MEMBER), 1, -1);
        assertDecisions(ledger.read(MEMBER + 1), -1, -1);
    }

    @Test public void copyingCiphertextCannotGrantAnotherAccountOrServer() throws Exception {
        ledger.write(MEMBER, decisions(1, 2));
        String encrypted = preferences.getString(entryKey(ledger, MEMBER), null);
        assertNotNull(encrypted);
        assertTrue(preferences.edit().putString(entryKey(ledger, MEMBER + 1), encrypted).commit());
        assertDecisions(ledger.read(MEMBER + 1), 0, 0);
        AndroidDiningConsentStore other = new AndroidDiningConsentStore(context, "https://other.example.test/");
        assertTrue(preferences.edit().putString(entryKey(other, MEMBER), encrypted).commit());
        assertDecisions(other.read(MEMBER), 0, 0);
        assertDecisions(ledger.read(MEMBER), 1, 2);
    }

    @Test public void missingIsDistinctFromCorruptWrongTypeAndTamperedEntries() throws Exception {
        assertNull(ledger.read(MEMBER));
        String entry = entryKey(ledger, MEMBER);
        assertTrue(preferences.edit().putString(entry, "not ciphertext").commit());
        assertDecisions(ledger.read(MEMBER), 0, 0);
        assertTrue("Corruption must remain authoritative, not become a missing legacy entry", preferences.contains(entry));
        assertTrue(preferences.edit().putInt(entry, 1).commit());
        assertDecisions(ledger.read(MEMBER), 0, 0);
        ledger.write(MEMBER, decisions(1, 2));
        String encrypted = preferences.getString(entry, null);
        char changed = encrypted.charAt(12) == 'A' ? 'B' : 'A';
        assertTrue(preferences.edit().putString(entry,
                encrypted.substring(0, 12) + changed + encrypted.substring(13)).commit());
        assertDecisions(ledger.read(MEMBER), 0, 0);
    }

    @Test public void unknownFormatAndExtraFieldsAreRejectedAndUnknownPurposeVersionsStayUnasked() throws Exception {
        for (byte[] invalid : new byte[][]{
                ByteBuffer.allocate(12).putInt(99).putInt(1).putInt(2).array(),
                ByteBuffer.allocate(16).putInt(1).putInt(1).putInt(2).putInt(1).array(),
                ByteBuffer.allocate(8).putInt(1).putInt(1).array()}) {
            putEncryptedPayload(ledger, MEMBER, invalid);
            assertDecisions(ledger.read(MEMBER), 0, 0);
        }
        putEncryptedPayload(ledger, MEMBER, ByteBuffer.allocate(12).putInt(1).putInt(999).putInt(2).array());
        assertDecisions(ledger.read(MEMBER), 0, 2);
        putEncryptedPayload(ledger, MEMBER, ByteBuffer.allocate(12).putInt(1).putInt(-1).putInt(999).array());
        assertDecisions(ledger.read(MEMBER), -1, 0);
    }

    @Test public void persistedLedgerContainsOnlyHashedKeysAndEncryptedDecisions() throws Exception {
        ledger.write(MEMBER, decisions(1, 2));
        ledger.write(MEMBER + 1, decisions(-1, -1));
        assertEquals(2, preferences.getAll().size());
        for (Map.Entry<String, ?> entry : preferences.getAll().entrySet()) {
            assertTrue(entry.getKey().matches("[a-f0-9]{64}"));
            assertTrue(entry.getValue() instanceof String);
        }
        File file = new File(context.getApplicationInfo().dataDir, "shared_prefs/" + PREFS + ".xml");
        String stored = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
        for (String absent : new String[]{Long.toString(MEMBER), ORIGIN, "memberId", "accessToken",
                "refreshToken", "profileCompleted", "fixture-access", "fixture-refresh"}) {
            assertFalse("The ledger must not store identity or login fields", stored.contains(absent));
        }
    }

    @Test public void failedWithdrawalTombstonesOnlyTheAffectedDecisionBeforeThrowing() throws Exception {
        ledger.write(MEMBER, decisions(1, 2));
        ledger.write(MEMBER + 1, decisions(-1, 2));
        rejectCommits(ledger, false);
        assertWriteFailsWithoutPrivateDetails(ledger, MEMBER);
        assertDecisions(new AndroidDiningConsentStore(context, ORIGIN).read(MEMBER), 0, 0);
        assertTrue(preferences.contains(entryKey(ledger, MEMBER)));
        assertEquals("", preferences.getString(entryKey(ledger, MEMBER), null));
        assertDecisions(new AndroidDiningConsentStore(context, ORIGIN).read(MEMBER + 1), -1, 2);
    }

    @Test public void failedWithdrawalCannotRemigrateGrantFromAnUnclearedLegacySession() throws Exception {
        AndroidSessionStore session = new AndroidSessionStore(context, ORIGIN);
        session.replace(account(MEMBER).withMenuComparisonConsent(1).withMealGuidanceConsent(2));
        ledger.write(MEMBER, decisions(1, 2));
        rejectCommits(ledger, false);
        assertWriteFailsWithoutPrivateDetails(ledger, MEMBER);
        // Simulate a process loss before the caller could clear the previous login snapshot.
        AndroidSessionStore uncleared = new AndroidSessionStore(context, ORIGIN);
        assertEquals(1, uncleared.current().menuComparisonConsentVersion);
        AccountConsentSessionStore restored = new AccountConsentSessionStore(uncleared,
                new AndroidDiningConsentStore(context, ORIGIN));
        assertNotNull(restored.current());
        assertEquals(0, restored.current().menuComparisonConsentVersion);
        assertEquals(0, restored.current().mealGuidanceConsentVersion);
        assertDecisions(new AndroidDiningConsentStore(context, ORIGIN).read(MEMBER), 0, 0);
    }

    @Test public void failedErasureInvalidatesOnlyLedgerKeySoOldGrantsCannotRevive() throws Exception {
        ledger.write(MEMBER, decisions(1, 2));
        ledger.write(MEMBER + 1, decisions(1, -1));
        AndroidSessionStore session = new AndroidSessionStore(context, ORIGIN);
        session.replace(account(MEMBER));
        rejectCommits(ledger, true);
        assertWriteFailsWithoutPrivateDetails(ledger, MEMBER);
        assertTrue("Fixture rejects every replacement, leaving ciphertext for the key-invalidation check",
                preferences.contains(entryKey(ledger, MEMBER)));
        AndroidDiningConsentStore fresh = new AndroidDiningConsentStore(context, ORIGIN);
        assertDecisions(fresh.read(MEMBER), 0, 0);
        assertDecisions(fresh.read(MEMBER + 1), 0, 0);
        assertNotNull("Ledger failure must not invalidate the independent session key",
                new AndroidSessionStore(context, ORIGIN).current());
    }

    private static DiningConsentStore.Decisions decisions(int manual, int guidance) {
        return new DiningConsentStore.Decisions(manual, guidance);
    }

    private static void assertDecisions(DiningConsentStore.Decisions actual, int manual, int guidance) {
        assertNotNull(actual);
        assertEquals(manual, actual.menuComparisonVersion);
        assertEquals(guidance, actual.mealGuidanceVersion);
    }

    private static SessionSnapshot account(long memberId) {
        JsonObject member = new JsonObject();
        member.addProperty("id", memberId);
        member.addProperty("profileCompleted", true);
        long now = System.currentTimeMillis();
        return new SessionSnapshot("synthetic-ledger-session", memberId, "fixture-access", "fixture-refresh",
                now + 600_000, now + 3_600_000, member);
    }

    private static String entryKey(AndroidDiningConsentStore store, long memberId) throws Exception {
        Method method = AndroidDiningConsentStore.class.getDeclaredMethod("entryKey", long.class);
        method.setAccessible(true);
        return (String) method.invoke(store, memberId);
    }

    private void putEncryptedPayload(AndroidDiningConsentStore store, long memberId, byte[] payload) throws Exception {
        Method aad = AndroidDiningConsentStore.class.getDeclaredMethod("associatedData", long.class);
        aad.setAccessible(true);
        Method encrypt = AndroidDiningConsentStore.class.getDeclaredMethod("encrypt", byte[].class, byte[].class);
        encrypt.setAccessible(true);
        String value = (String) encrypt.invoke(store, payload, aad.invoke(store, memberId));
        assertTrue(preferences.edit().putString(entryKey(store, memberId), value).commit());
    }

    /** Only this isolated fixture suppresses commit; production SharedPreferences is never replaced. */
    private void rejectCommits(AndroidDiningConsentStore store, boolean rejectErase) throws Exception {
        AtomicInteger commits = new AtomicInteger();
        SharedPreferences failing = (SharedPreferences) Proxy.newProxyInstance(SharedPreferences.class.getClassLoader(),
                new Class<?>[]{SharedPreferences.class}, (proxy, method, arguments) -> {
                    if (!"edit".equals(method.getName())) return invoke(method, preferences, arguments);
                    SharedPreferences.Editor editor = preferences.edit();
                    return Proxy.newProxyInstance(SharedPreferences.Editor.class.getClassLoader(),
                            new Class<?>[]{SharedPreferences.Editor.class}, (editorProxy, edit, values) -> {
                                if ("commit".equals(edit.getName()) && (commits.getAndIncrement() == 0 || rejectErase)) return false;
                                Object result = invoke(edit, editor, values);
                                return result == editor ? editorProxy : result;
                            });
                });
        Field field = AndroidDiningConsentStore.class.getDeclaredField("preferences");
        field.setAccessible(true);
        field.set(store, failing);
    }

    private static Object invoke(Method method, Object target, Object[] arguments) throws Throwable {
        try { return method.invoke(target, arguments); }
        catch (InvocationTargetException failure) { throw failure.getCause(); }
    }

    private static void assertWriteFailsWithoutPrivateDetails(AndroidDiningConsentStore store, long memberId) {
        try {
            store.write(memberId, decisions(-1, -1));
            fail("A failed durable update must not report a saved withdrawal");
        } catch (IllegalStateException expected) {
            assertFalse(expected.getMessage().contains(Long.toString(memberId)));
            assertFalse(expected.getMessage().contains(ORIGIN));
            assertNull(expected.getCause());
        }
    }
}
