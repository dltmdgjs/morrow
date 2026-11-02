package com.daniel.health.morrow.remote;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import com.google.gson.Gson;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Independent app-private, origin-bound AES-GCM storage; never falls back to plaintext. */
final class AndroidSessionStore implements SessionStore {
    private static final String ALIAS = "morrow_remote_session_aes_v1";
    private static final Object KEY_LOCK = new Object();
    private final SharedPreferences preferences;
    private final byte[] associatedData;
    private final Gson gson = new Gson();
    private SessionSnapshot current;
    private boolean lastClearPersistent = true;

    AndroidSessionStore(Context context, String origin) {
        preferences = context.getSharedPreferences("morrow_remote_session_v1", Context.MODE_PRIVATE);
        associatedData = ("morrow-session-v1|" + origin).getBytes(StandardCharsets.UTF_8);
        String encrypted = preferences.getString("encrypted_session", null);
        if (encrypted != null) {
            try {
                current = gson.fromJson(decrypt(encrypted), SessionSnapshot.class);
                if (current == null || current.memberId <= 0 || current.sessionKey == null
                        || current.accessToken == null || current.refreshToken == null || current.member == null
                        || current.refreshExpiresAt <= System.currentTimeMillis()) clear();
                else if (current.menuComparisonConsentVersion != -1
                        && current.menuComparisonConsentVersion != 0
                        && current.menuComparisonConsentVersion != HealthGateway.MENU_COMPARISON_CONSENT_VERSION)
                    current = current.withMenuComparisonConsent(0);
                if (current != null && current.mealGuidanceConsentVersion != -1
                        && current.mealGuidanceConsentVersion != 0
                        && current.mealGuidanceConsentVersion != HealthGateway.MEAL_GUIDANCE_CONSENT_VERSION)
                    current = current.withMealGuidanceConsent(0);
            } catch (Exception invalid) {
                // Key invalidation, changed API origin or corrupt storage requires a fresh login.
                clear();
            }
        }
    }

    @Override public synchronized SessionSnapshot current() { return current; }

    @Override public synchronized void replace(SessionSnapshot next) {
        try {
            String encrypted = encrypt(gson.toJson(next));
            if (!preferences.edit().putString("encrypted_session", encrypted).commit()) {
                throw new IllegalStateException("Secure session persistence failed");
            }
            current = next;
            lastClearPersistent = true;
        } catch (Exception failure) {
            throw new IllegalStateException("Secure session storage unavailable");
        }
    }

    @Override public synchronized boolean replaceIfCurrent(SessionSnapshot expected, SessionSnapshot next) {
        if (current == null || !current.sameTokens(expected) || !current.sameSession(next)) return false;
        replace(next.withMenuComparisonConsent(current.menuComparisonConsentVersion)
                .withMealGuidanceConsent(current.mealGuidanceConsentVersion));
        return true;
    }

    @Override public synchronized boolean updateMenuComparisonConsent(SessionSnapshot expected, int version) {
        return SessionStore.super.updateMenuComparisonConsent(expected, version);
    }

    @Override public synchronized boolean clearIfCurrent(SessionSnapshot expected) {
        if (current == null || !current.sameTokens(expected)) return false;
        clear();
        return true;
    }

    @Override public synchronized SessionSnapshot clear() {
        SessionSnapshot previous = current;
        current = null;
        lastClearPersistent = SessionErasure.erase(
                () -> preferences.edit().clear().commit(), AndroidSessionStore::invalidateKey);
        return previous;
    }

    @Override public synchronized boolean lastClearWasPersistent() { return lastClearPersistent; }

    private String encrypt(String value) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key());
        cipher.updateAAD(associatedData);
        byte[] iv = cipher.getIV();
        byte[] ciphertext = cipher.doFinal(value.getBytes(StandardCharsets.UTF_8));
        ByteBuffer payload = ByteBuffer.allocate(4 + iv.length + ciphertext.length);
        payload.putInt(iv.length).put(iv).put(ciphertext);
        return Base64.encodeToString(payload.array(), Base64.NO_WRAP);
    }

    private String decrypt(String value) throws Exception {
        ByteBuffer payload = ByteBuffer.wrap(Base64.decode(value, Base64.NO_WRAP));
        if (payload.remaining() < 4) throw new IllegalArgumentException("Invalid encrypted session");
        int length = payload.getInt();
        if (length != 12 || payload.remaining() <= length + 16) {
            throw new IllegalArgumentException("Invalid encrypted session");
        }
        byte[] iv = new byte[length]; payload.get(iv);
        byte[] ciphertext = new byte[payload.remaining()]; payload.get(ciphertext);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, iv));
        cipher.updateAAD(associatedData);
        return new String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8);
    }

    private static SecretKey key() throws Exception {
        synchronized (KEY_LOCK) {
            KeyStore store = KeyStore.getInstance("AndroidKeyStore");
            store.load(null);
            SecretKey existing = (SecretKey) store.getKey(ALIAS, null);
            if (existing != null) return existing;
            KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
            generator.init(new KeyGenParameterSpec.Builder(ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                    .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setRandomizedEncryptionRequired(true).build());
            return generator.generateKey();
        }
    }

    private static void invalidateKey() throws Exception {
        synchronized (KEY_LOCK) {
            KeyStore store = KeyStore.getInstance("AndroidKeyStore");
            store.load(null);
            store.deleteEntry(ALIAS);
            if (store.containsAlias(ALIAS)) throw new IllegalStateException("Session key was not invalidated");
        }
    }
}
