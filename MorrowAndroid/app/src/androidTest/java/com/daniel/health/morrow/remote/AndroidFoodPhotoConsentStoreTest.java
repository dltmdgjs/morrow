package com.daniel.health.morrow.remote;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.daniel.health.morrow.BuildConfig;
import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

/** AndroidKeyStore tests with synthetic identities and remapped test-only preferences in the disposable package. */
@RunWith(AndroidJUnit4.class)
public final class AndroidFoodPhotoConsentStoreTest {
    private static final String ORIGIN = "https://photo-consent.example.test/";
    private static final String PREFS = "morrow_account_food_photo_consent_v1";
    private static final String TEST_PREFIX = "food_photo_store_test_";
    private static final long MEMBER = 9021837465123L;
    private Context target, fixture;
    private SharedPreferences preferences;
    private AndroidFoodPhotoConsentStore ledger;
    private final List<SharedPreferences> cleanup = new ArrayList<>();

    @Before public void createOnlyDisposableTestNamespaces() {
        Context candidate = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("com.daniel.health.morrow.e2e", candidate.getPackageName());
        assertEquals("http://10.0.2.2:18090/", BuildConfig.API_BASE_URL);
        assertFalse(BuildConfig.MAPS_CONFIGURED); assertFalse(BuildConfig.GOOGLE_LOGIN_CONFIGURED);
        assertFalse("Do not run in an authenticated package", candidate.getSharedPreferences(
                "morrow_remote_session_v1", Context.MODE_PRIVATE).contains("encrypted_session"));
        // Cleanup targets are assigned only after every package/environment guard passes.
        target = candidate;
        fixture = new ContextWrapper(target) {
            @Override public SharedPreferences getSharedPreferences(String name, int mode) {
                SharedPreferences value = target.getSharedPreferences(TEST_PREFIX + name, mode);
                if (!cleanup.contains(value)) cleanup.add(value);
                return value;
            }
        };
        preferences = fixture.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        assertTrue(preferences.edit().clear().commit()); ledger = new AndroidFoodPhotoConsentStore(fixture);
    }

    @After public void removeOnlyRemappedTestPreferences() {
        for (SharedPreferences value : cleanup) assertTrue(value.edit().clear().commit());
        cleanup.clear();
        // Never clear a real dining/session ledger or invalidate its encryption key.
    }

    @Test public void decisionsSurviveRecreationAndPreserveOldPositiveVersionsWithoutUpgradingThem() {
        ledger.write(ORIGIN, MEMBER, 1);
        assertEquals(1, new AndroidFoodPhotoConsentStore(fixture).read(ORIGIN, MEMBER));
        ledger.write(ORIGIN, MEMBER, 99);
        assertEquals(99, new AndroidFoodPhotoConsentStore(fixture).read(ORIGIN, MEMBER));
        ledger.write(ORIGIN, MEMBER, -1);
        assertEquals(-1, new AndroidFoodPhotoConsentStore(fixture).read(ORIGIN, MEMBER));
        ledger.write(ORIGIN, MEMBER, 0);
        assertEquals(0, new AndroidFoodPhotoConsentStore(fixture).read(ORIGIN, MEMBER));
    }

    @Test public void accountAndCompleteApiEnvironmentAreIndependentButCanonicalUrlsAgree() {
        ledger.write(ORIGIN, MEMBER, 1);
        assertEquals(1, ledger.read("https://PHOTO-CONSENT.example.test:443/", MEMBER));
        assertEquals(0, ledger.read(ORIGIN, MEMBER + 1));
        for (String other : new String[]{"https://other.example.test/", "http://photo-consent.example.test/",
                "https://photo-consent.example.test:8443/", "https://photo-consent.example.test/a/",
                "https://photo-consent.example.test/b/"}) {
            assertEquals(0, ledger.read(other, MEMBER)); ledger.write(other, MEMBER, -1);
            assertEquals(-1, ledger.read(other, MEMBER)); assertEquals(1, ledger.read(ORIGIN, MEMBER));
        }
        ledger.write(ORIGIN, MEMBER + 1, -1);
        assertEquals(1, ledger.read(ORIGIN, MEMBER)); assertEquals(-1, ledger.read(ORIGIN, MEMBER + 1));
    }

    @Test public void movingCiphertextCannotGrantAnotherAccountOrApiEnvironment() throws Exception {
        ledger.write(ORIGIN, MEMBER, 1); String encrypted = preferences.getString(entry(ORIGIN, MEMBER), null);
        assertNotNull(encrypted);
        assertTrue(preferences.edit().putString(entry(ORIGIN, MEMBER + 1), encrypted).commit());
        assertEquals(0, ledger.read(ORIGIN, MEMBER + 1));
        String other = "https://other.example.test/";
        assertTrue(preferences.edit().putString(entry(other, MEMBER), encrypted).commit());
        assertEquals(0, ledger.read(other, MEMBER)); assertEquals(1, ledger.read(ORIGIN, MEMBER));
    }

    @Test public void absentCorruptWrongTypeAndTamperedEntriesNeverAuthorizeTransmission() throws Exception {
        assertEquals(0, ledger.read(ORIGIN, MEMBER)); String entry = entry(ORIGIN, MEMBER);
        assertTrue(preferences.edit().putString(entry, "not ciphertext").commit()); assertEquals(0, ledger.read(ORIGIN, MEMBER));
        assertTrue(preferences.edit().putInt(entry, 1).commit()); assertEquals(0, ledger.read(ORIGIN, MEMBER));
        ledger.write(ORIGIN, MEMBER, 1); String encrypted = preferences.getString(entry, null); assertNotNull(encrypted);
        char changed = encrypted.charAt(12) == 'A' ? 'B' : 'A';
        assertTrue(preferences.edit().putString(entry,
                encrypted.substring(0, 12) + changed + encrypted.substring(13)).commit());
        assertEquals(0, ledger.read(ORIGIN, MEMBER)); assertTrue(preferences.contains(entry));
    }

    @Test public void unknownFormatsLengthsAndInvalidDecisionsReadAsNoConsent() throws Exception {
        for (byte[] payload : new byte[][]{
                ByteBuffer.allocate(8).putInt(99).putInt(1).array(),
                ByteBuffer.allocate(12).putInt(1).putInt(1).putInt(1).array(),
                ByteBuffer.allocate(4).putInt(1).array(),
                ByteBuffer.allocate(8).putInt(1).putInt(-2).array()}) {
            putEncrypted(payload); assertEquals(0, ledger.read(ORIGIN, MEMBER));
        }
        putEncrypted(ByteBuffer.allocate(8).putInt(1).putInt(1).array()); assertEquals(1, ledger.read(ORIGIN, MEMBER));
        putEncrypted(ByteBuffer.allocate(8).putInt(1).putInt(-1).array()); assertEquals(-1, ledger.read(ORIGIN, MEMBER));
    }

    @Test public void photoDecisionsNeverImportOrAlterOtherPurposePreferences() throws Exception {
        ledger.write(ORIGIN, MEMBER, 1);
        String entry = entry(ORIGIN, MEMBER), photoCiphertext = preferences.getString(entry, null);
        SharedPreferences dining = fixture.getSharedPreferences("morrow_account_dining_consent_v1", Context.MODE_PRIVATE);
        SharedPreferences sessions = fixture.getSharedPreferences("morrow_remote_session_v1", Context.MODE_PRIVATE);
        assertTrue(dining.edit().clear().putString(entry, photoCiphertext).putString("existing_dining_decision", "fixture").commit());
        assertTrue(sessions.edit().clear().putString("encrypted_session", "synthetic-existing-session").commit());
        Map<String, ?> diningBefore = new HashMap<>(dining.getAll()), sessionsBefore = new HashMap<>(sessions.getAll());
        assertTrue(preferences.edit().remove(entry).commit());
        assertEquals("Even valid photo ciphertext in another namespace is not permission", 0,
                new AndroidFoodPhotoConsentStore(fixture).read(ORIGIN, MEMBER));
        ledger.write(ORIGIN, MEMBER, 1); ledger.write(ORIGIN, MEMBER, -1);
        assertEquals(diningBefore, dining.getAll()); assertEquals(sessionsBefore, sessions.getAll());
    }

    @Test public void persistedPhotoLedgerContainsOnlyHashedKeysAndEncryptedVersionDecisions() throws Exception {
        ledger.write(ORIGIN, MEMBER, 1); ledger.write(ORIGIN, MEMBER + 1, -1);
        assertEquals(2, preferences.getAll().size());
        for (Map.Entry<String, ?> value : preferences.getAll().entrySet()) {
            assertTrue(value.getKey().matches("[a-f0-9]{64}")); assertTrue(value.getValue() instanceof String);
        }
        File file = new File(target.getApplicationInfo().dataDir, "shared_prefs/" + TEST_PREFIX + PREFS + ".xml");
        String stored = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
        for (String absent : new String[]{Long.toString(MEMBER), ORIGIN, "memberId", "accessToken", "refreshToken", "photo.jpg"})
            assertFalse("Only encrypted decisions may be persisted", stored.contains(absent));
    }

    @Test public void failedWithdrawalTombstonesOnlyTheAffectedPhotoDecision() throws Exception {
        ledger.write(ORIGIN, MEMBER, 1); ledger.write(ORIGIN, MEMBER + 1, 99); rejectCommits(false);
        assertWriteFailure(); assertEquals("", preferences.getString(entry(ORIGIN, MEMBER), null));
        AndroidFoodPhotoConsentStore fresh = new AndroidFoodPhotoConsentStore(fixture);
        assertEquals(0, fresh.read(ORIGIN, MEMBER)); assertEquals(99, fresh.read(ORIGIN, MEMBER + 1));
    }

    @Test public void failedTombstoneInvalidatesOnlyTheIndependentPhotoKey() throws Exception {
        ledger.write(ORIGIN, MEMBER, 1); ledger.write(ORIGIN, MEMBER + 1, 1);
        SharedPreferences dining = fixture.getSharedPreferences("morrow_account_dining_consent_v1", Context.MODE_PRIVATE);
        assertTrue(dining.edit().clear().putString("existing_dining_decision", "synthetic-encrypted-value").commit());
        Map<String, ?> before = new HashMap<>(dining.getAll());
        boolean diningKey = keyExists("morrow_account_dining_consent_aes_v1"), sessionKey = keyExists("morrow_remote_session_aes_v1");
        rejectCommits(true); assertWriteFailure();
        assertTrue(preferences.contains(entry(ORIGIN, MEMBER)));
        AndroidFoodPhotoConsentStore fresh = new AndroidFoodPhotoConsentStore(fixture);
        assertEquals(0, fresh.read(ORIGIN, MEMBER)); assertEquals(0, fresh.read(ORIGIN, MEMBER + 1));
        assertEquals(before, dining.getAll()); assertEquals(diningKey, keyExists("morrow_account_dining_consent_aes_v1"));
        assertEquals(sessionKey, keyExists("morrow_remote_session_aes_v1"));
    }

    private String entry(String apiBaseUrl, long memberId) throws Exception {
        Method method = AndroidFoodPhotoConsentStore.class.getDeclaredMethod("entryKey", String.class, long.class);
        method.setAccessible(true); return (String) method.invoke(ledger, apiBaseUrl, memberId);
    }

    private void putEncrypted(byte[] payload) throws Exception {
        Method aad = AndroidFoodPhotoConsentStore.class.getDeclaredMethod("associatedData", String.class, long.class);
        aad.setAccessible(true);
        Method encrypt = AndroidFoodPhotoConsentStore.class.getDeclaredMethod("encrypt", byte[].class, byte[].class);
        encrypt.setAccessible(true);
        String ciphertext = (String) encrypt.invoke(ledger, payload, aad.invoke(ledger, ORIGIN, MEMBER));
        assertTrue(preferences.edit().putString(entry(ORIGIN, MEMBER), ciphertext).commit());
    }

    private void rejectCommits(boolean everyCommit) throws Exception {
        AtomicInteger commits = new AtomicInteger(); SharedPreferences original = preferences;
        SharedPreferences failing = (SharedPreferences) Proxy.newProxyInstance(SharedPreferences.class.getClassLoader(),
                new Class<?>[]{SharedPreferences.class}, (proxy, method, arguments) -> {
                    if (!"edit".equals(method.getName())) return invoke(method, original, arguments);
                    SharedPreferences.Editor editor = original.edit();
                    return Proxy.newProxyInstance(SharedPreferences.Editor.class.getClassLoader(),
                            new Class<?>[]{SharedPreferences.Editor.class}, (editorProxy, action, values) -> {
                                if ("commit".equals(action.getName()) && (everyCommit || commits.getAndIncrement() == 0)) return false;
                                Object result = invoke(action, editor, values); return result == editor ? editorProxy : result;
                            });
                });
        Field field = AndroidFoodPhotoConsentStore.class.getDeclaredField("preferences"); field.setAccessible(true); field.set(ledger, failing);
    }

    private void assertWriteFailure() {
        try { ledger.write(ORIGIN, MEMBER, -1); fail("Failed persistence must not be reported as consent success"); }
        catch (IllegalStateException expected) {
            assertFalse(expected.getMessage().contains(ORIGIN)); assertFalse(expected.getMessage().contains(Long.toString(MEMBER)));
        }
    }

    private static Object invoke(Method method, Object receiver, Object[] arguments) throws Throwable {
        try { return method.invoke(receiver, arguments); }
        catch (InvocationTargetException failure) { throw failure.getCause(); }
    }

    private static boolean keyExists(String alias) throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore"); store.load(null); return store.containsAlias(alias);
    }
}
