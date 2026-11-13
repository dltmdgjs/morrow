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

/** Independent encrypted photo decisions. No dining/session data, key, migration, or plaintext fallback. */
final class AndroidFoodPhotoConsentStore implements FoodPhotoConsentStore {
    private static final String PREFERENCES = "morrow_account_food_photo_consent_v1";
    private static final String ALIAS = "morrow_account_food_photo_consent_aes_v1";
    private static final int FORMAT_VERSION = 1;
    private static final int PAYLOAD_BYTES = 2 * Integer.BYTES;
    private static final Object STORAGE_LOCK = new Object();
    private final SharedPreferences preferences;

    AndroidFoodPhotoConsentStore(Context context) {
        preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE);
    }

    @Override public int read(String apiBaseUrl, long memberId) {
        synchronized (STORAGE_LOCK) {
            String entry = entryKey(apiBaseUrl, memberId);
            try {
                if (!preferences.contains(entry)) return 0;
                String encrypted = preferences.getString(entry, null);
                if (encrypted == null) return 0;
                byte[] plain = decrypt(encrypted, associatedData(apiBaseUrl, memberId));
                if (plain.length != PAYLOAD_BYTES) return 0;
                ByteBuffer payload = ByteBuffer.wrap(plain);
                if (payload.getInt() != FORMAT_VERSION) return 0;
                int version = payload.getInt();
                FoodPhotoConsentStore.requireVersion(version);
                // The gateway, not this format adapter, compares a positive version with its current notice.
                return version;
            } catch (Exception unavailable) {
                return 0;
            }
        }
    }

    @Override public void write(String apiBaseUrl, long memberId, int version) {
        FoodPhotoConsentStore.requireVersion(version);
        synchronized (STORAGE_LOCK) {
            String entry = entryKey(apiBaseUrl, memberId);
            try {
                byte[] plain = ByteBuffer.allocate(PAYLOAD_BYTES).putInt(FORMAT_VERSION).putInt(version).array();
                String encrypted = encrypt(plain, associatedData(apiBaseUrl, memberId));
                if (!preferences.edit().putString(entry, encrypted).commit())
                    throw new IllegalStateException("Photo consent persistence failed");
            } catch (Exception unavailable) {
                // An unsuccessful grant/withdrawal must not silently restore the preceding grant after restart.
                // Tombstone this entry first; invalidate only the independent photo key as a fallback.
                boolean erased = SessionErasure.erase(
                        () -> preferences.edit().putString(entry, "").commit(), AndroidFoodPhotoConsentStore::invalidateKey);
                throw new IllegalStateException(erased
                        ? "Secure photo consent storage unavailable"
                        : "Secure photo consent storage could not be cleared");
            }
        }
    }

    private byte[] associatedData(String apiBaseUrl, long memberId) {
        return ("morrow-account-food-photo-consent-v1|" + FoodPhotoConsentStore.accountScope(apiBaseUrl, memberId))
                .getBytes(StandardCharsets.UTF_8);
    }

    private String entryKey(String apiBaseUrl, long memberId) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(associatedData(apiBaseUrl, memberId));
            StringBuilder result = new StringBuilder(digest.length * 2);
            for (byte value : digest) {
                result.append(Character.forDigit((value >>> 4) & 15, 16));
                result.append(Character.forDigit(value & 15, 16));
            }
            return result.toString();
        } catch (java.security.NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException("Secure photo consent storage unavailable");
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
        if (value.length() > 128) throw new IllegalArgumentException("Invalid encrypted photo consent");
        ByteBuffer payload = ByteBuffer.wrap(Base64.decode(value, Base64.NO_WRAP));
        if (payload.remaining() < Integer.BYTES || payload.getInt() != 12 || payload.remaining() < 12 + 16)
            throw new IllegalArgumentException("Invalid encrypted photo consent");
        byte[] iv = new byte[12]; payload.get(iv);
        byte[] ciphertext = new byte[payload.remaining()]; payload.get(ciphertext);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key(false), new GCMParameterSpec(128, iv));
        cipher.updateAAD(associatedData);
        return cipher.doFinal(ciphertext);
    }

    private static SecretKey key(boolean create) throws Exception {
        // All key access, including failure recovery, holds this purpose's independent STORAGE_LOCK.
        KeyStore store = KeyStore.getInstance("AndroidKeyStore"); store.load(null);
        SecretKey existing = (SecretKey) store.getKey(ALIAS, null);
        if (existing != null) return existing;
        if (!create) throw new IllegalStateException("Photo consent key unavailable");
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true).build());
        return generator.generateKey();
    }

    private static void invalidateKey() throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore"); store.load(null);
        store.deleteEntry(ALIAS);
        if (store.containsAlias(ALIAS)) throw new IllegalStateException("Photo consent key was not invalidated");
    }
}
