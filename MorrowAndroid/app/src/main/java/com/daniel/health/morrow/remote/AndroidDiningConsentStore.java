package com.daniel.health.morrow.remote;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.MessageDigest;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import okhttp3.HttpUrl;

/**
 * Device-local account decisions, independent of login credentials and their encryption key.
 * The only encrypted fields are a format version and the two purpose-specific decisions.
 */
final class AndroidDiningConsentStore implements DiningConsentStore {
    private static final String PREFERENCES = "morrow_account_dining_consent_v1";
    private static final String ALIAS = "morrow_account_dining_consent_aes_v1";
    private static final int FORMAT_VERSION = 1;
    private static final int PAYLOAD_BYTES = 3 * Integer.BYTES;
    private static final Object STORAGE_LOCK = new Object();
    private final SharedPreferences preferences;
    private final String apiBaseUrl;

    AndroidDiningConsentStore(Context context, String apiBaseUrl) {
        HttpUrl url = HttpUrl.get(apiBaseUrl);
        if (!url.username().isEmpty() || !url.password().isEmpty()
                || url.query() != null || url.fragment() != null) {
            throw new IllegalArgumentException("Consent storage requires an API base URL");
        }
        // HttpUrl normalizes host names and default ports; do not collapse distinct base paths.
        this.apiBaseUrl = url.toString();
        preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE);
    }

    @Override public Decisions read(long memberId) {
        synchronized (STORAGE_LOCK) {
            String entry = entryKey(memberId);
            try {
                if (!preferences.contains(entry)) return null;
                String encrypted = preferences.getString(entry, null);
                if (encrypted == null) return Decisions.NONE;
                byte[] plain = decrypt(encrypted, associatedData(memberId));
                if (plain.length != PAYLOAD_BYTES) return Decisions.NONE;
                ByteBuffer payload = ByteBuffer.wrap(plain);
                if (payload.getInt() != FORMAT_VERSION) return Decisions.NONE;
                return new Decisions(payload.getInt(), payload.getInt());
            } catch (Exception unavailable) {
                // An existing but invalid entry is authoritative, not a missing legacy decision.
                // In particular, never restore a stale session grant after ciphertext corruption.
                return Decisions.NONE;
            }
        }
    }

    @Override public void write(long memberId, Decisions decisions) {
        synchronized (STORAGE_LOCK) {
            String entry = entryKey(memberId);
            if (decisions == null) throw new IllegalArgumentException("Consent decisions are required");
            try {
                byte[] plain = ByteBuffer.allocate(PAYLOAD_BYTES).putInt(FORMAT_VERSION)
                        .putInt(decisions.menuComparisonVersion).putInt(decisions.mealGuidanceVersion).array();
                String encrypted = encrypt(plain, associatedData(memberId));
                if (!preferences.edit().putString(entry, encrypted).commit()) {
                    throw new IllegalStateException("Consent persistence failed");
                }
            } catch (Exception unavailable) {
                // Replace old ciphertext with an authoritative invalid marker, not a missing entry:
                // a crash before clearing the old session must not trigger legacy-grant migration.
                // If replacement fails, invalidate only this ledger's key, never the session key.
                boolean erased = SessionErasure.erase(
                        () -> preferences.edit().putString(entry, "").commit(), AndroidDiningConsentStore::invalidateKey);
                throw new IllegalStateException(erased
                        ? "Secure consent storage unavailable"
                        : "Secure consent storage could not be cleared");
            }
        }
    }

    private byte[] associatedData(long memberId) {
        if (memberId <= 0) throw new IllegalArgumentException("Authenticated account required");
        return ("morrow-account-dining-consent-v1|" + apiBaseUrl + "|" + memberId)
                .getBytes(StandardCharsets.UTF_8);
    }

    private String entryKey(long memberId) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(associatedData(memberId));
            StringBuilder result = new StringBuilder(digest.length * 2);
            for (byte value : digest) {
                result.append(Character.forDigit((value >>> 4) & 15, 16));
                result.append(Character.forDigit(value & 15, 16));
            }
            return result.toString();
        } catch (java.security.NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException("Secure consent storage unavailable");
        }
    }

    private String encrypt(byte[] value, byte[] associatedData) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key(true));
        cipher.updateAAD(associatedData);
        byte[] iv = cipher.getIV();
        byte[] ciphertext = cipher.doFinal(value);
        return Base64.encodeToString(ByteBuffer.allocate(Integer.BYTES + iv.length + ciphertext.length)
                .putInt(iv.length).put(iv).put(ciphertext).array(), Base64.NO_WRAP);
    }

    private byte[] decrypt(String value, byte[] associatedData) throws Exception {
        if (value.length() > 128) throw new IllegalArgumentException("Invalid encrypted consent");
        ByteBuffer payload = ByteBuffer.wrap(Base64.decode(value, Base64.NO_WRAP));
        if (payload.remaining() < Integer.BYTES || payload.getInt() != 12 || payload.remaining() < 12 + 16) {
            throw new IllegalArgumentException("Invalid encrypted consent");
        }
        byte[] iv = new byte[12];
        payload.get(iv);
        byte[] ciphertext = new byte[payload.remaining()];
        payload.get(ciphertext);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key(false), new GCMParameterSpec(128, iv));
        cipher.updateAAD(associatedData);
        return cipher.doFinal(ciphertext);
    }

    private static SecretKey key(boolean create) throws Exception {
        // Every caller holds STORAGE_LOCK, including key invalidation after a failed write.
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        SecretKey existing = (SecretKey) store.getKey(ALIAS, null);
        if (existing != null) return existing;
        if (!create) throw new IllegalStateException("Consent key unavailable");
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true).build());
        return generator.generateKey();
    }

    private static void invalidateKey() throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        store.deleteEntry(ALIAS);
        if (store.containsAlias(ALIAS)) throw new IllegalStateException("Consent key was not invalidated");
    }
}
