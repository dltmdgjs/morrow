package com.daniel.health.morrow.reminders;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import okhttp3.HttpUrl;

/** Device-local reminder decisions and minimal booleans, never credentials or health values. */
public final class ReminderStore {
    private static final String PREFERENCES = "morrow_local_reminders_v1";
    private static final String KEY_ALIAS = "morrow_local_reminders_aes_v1";
    private static final int VERSION = 1;
    private static final int MAX_CIPHERTEXT_CHARS = 2048;
    private static final Object STORAGE_LOCK = new Object();
    private static boolean keyUnavailable;
    private final SharedPreferences preferences;
    private final String origin;

    public ReminderStore(Context context, String origin) {
        HttpUrl url = HttpUrl.get(Objects.requireNonNull(origin));
        if (!url.username().isEmpty() || !url.password().isEmpty()
                || url.query() != null || url.fragment() != null) {
            throw new IllegalArgumentException("Reminder storage requires an API base URL");
        }
        this.origin = url.toString();
        preferences = context.getApplicationContext().getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE);
    }

    public State read(String accountKey) {
        synchronized (STORAGE_LOCK) {
            try {
                String key = entryKey(accountKey);
                if (keyUnavailable || !preferences.contains(key)) return State.empty();
                String encrypted = preferences.getString(key, null);
                if (encrypted == null || encrypted.isEmpty()) return State.empty();
                return decode(decrypt(encrypted, associatedData(accountKey)));
            } catch (Exception unavailable) {
                // An unreadable decision must never enable a reminder or restore another account.
                return State.empty();
            }
        }
    }

    public boolean write(String accountKey, State value) {
        synchronized (STORAGE_LOCK) {
            String entry;
            try { entry = entryKey(accountKey); }
            catch (RuntimeException invalidAccount) { return false; }
            try {
                if (value == null) throw new IllegalArgumentException("Reminder state is required");
                // A previous failed erasure must be resolved before reopening this ledger.
                if (keyUnavailable) invalidateKey();
                String encrypted = encrypt(encode(value), associatedData(accountKey));
                if (!preferences.edit().putString(entry, encrypted).commit()) {
                    throw new IllegalStateException("Reminder persistence failed");
                }
                keyUnavailable = false;
                return true;
            } catch (Exception unavailable) {
                // Fail closed after failed settings/withdrawal writes. Do not touch login or other ledgers.
                try {
                    if (preferences.edit().putString(entry, "").commit()) return false;
                } catch (RuntimeException ignored) { }
                keyUnavailable = true;
                try { invalidateKey(); } catch (Exception ignored) { }
                return false;
            }
        }
    }

    public static final class State {
        public final ReminderPolicy.Settings settings;
        public final ReminderPolicy.Snapshot snapshot;
        public final String sessionMarker;
        public final Map<ReminderPolicy.Kind, LocalDate> delivered;

        public State(ReminderPolicy.Settings settings, ReminderPolicy.Snapshot snapshot,
                String sessionMarker, Map<ReminderPolicy.Kind, LocalDate> delivered) {
            this.settings = Objects.requireNonNull(settings);
            this.snapshot = snapshot;
            if (sessionMarker != null && !sessionMarker.matches("[A-Za-z0-9_.:-]{1,128}")) {
                throw new IllegalArgumentException("Invalid reminder session scope");
            }
            if (snapshot != null && sessionMarker == null) throw new IllegalArgumentException("Snapshot scope is required");
            this.sessionMarker = sessionMarker;
            EnumMap<ReminderPolicy.Kind, LocalDate> dates = new EnumMap<>(ReminderPolicy.Kind.class);
            if (delivered != null) {
                for (Map.Entry<ReminderPolicy.Kind, LocalDate> entry : delivered.entrySet()) {
                    dates.put(Objects.requireNonNull(entry.getKey()), Objects.requireNonNull(entry.getValue()));
                }
            }
            this.delivered = Collections.unmodifiableMap(dates);
        }

        public static State empty() {
            return new State(ReminderPolicy.Settings.defaults(), null, null, Collections.emptyMap());
        }

        public State withSettings(ReminderPolicy.Settings next) {
            return new State(next, snapshot, sessionMarker, delivered);
        }

        public State withSnapshot(String marker, ReminderPolicy.Snapshot next) {
            return new State(settings, next, marker, delivered);
        }

        public State withDelivered(ReminderPolicy.Kind kind, LocalDate date) {
            EnumMap<ReminderPolicy.Kind, LocalDate> next = new EnumMap<>(ReminderPolicy.Kind.class);
            next.putAll(delivered); next.put(Objects.requireNonNull(kind), Objects.requireNonNull(date));
            return new State(settings, snapshot, sessionMarker, next);
        }

        /** Same-account re-login keeps choices/deduplication, not the previous session's health state. */
        public State forSession(String marker) {
            return Objects.equals(sessionMarker, marker) ? this : new State(settings, null, marker, delivered);
        }
    }

    private byte[] associatedData(String accountKey) {
        if (accountKey == null || !accountKey.matches("[A-Za-z0-9_.:-]{1,256}")) {
            throw new IllegalArgumentException("Authenticated reminder scope required");
        }
        return ("morrow-local-reminders-v1|" + origin + "|" + accountKey).getBytes(StandardCharsets.UTF_8);
    }

    private String entryKey(String accountKey) {
        try {
            byte[] bytes = MessageDigest.getInstance("SHA-256").digest(associatedData(accountKey));
            StringBuilder result = new StringBuilder(64);
            for (byte value : bytes) {
                result.append(Character.forDigit((value >>> 4) & 15, 16));
                result.append(Character.forDigit(value & 15, 16));
            }
            return result.toString();
        } catch (java.security.NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException("Secure reminder storage unavailable");
        }
    }

    private static byte[] encode(State value) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        out.writeInt(VERSION);
        for (ReminderPolicy.Kind kind : ReminderPolicy.Kind.values()) {
            out.writeBoolean(value.settings.enabled(kind)); out.writeInt(value.settings.minute(kind));
        }
        out.writeUTF(value.sessionMarker == null ? "" : value.sessionMarker);
        out.writeBoolean(value.snapshot != null);
        if (value.snapshot != null) {
            ReminderPolicy.Snapshot snapshot = value.snapshot;
            out.writeLong(snapshot.date.toEpochDay());
            out.writeBoolean(snapshot.recordKnown); out.writeBoolean(snapshot.hasRecord);
            out.writeBoolean(snapshot.aiWorkoutKnown); out.writeBoolean(snapshot.hasPendingAiWorkout);
            out.writeBoolean(snapshot.sharedWorkoutKnown); out.writeBoolean(snapshot.hasPendingSharedWorkout);
            out.writeBoolean(snapshot.missionKnown); out.writeBoolean(snapshot.hasPendingMission);
        }
        for (ReminderPolicy.Kind kind : ReminderPolicy.Kind.values()) {
            LocalDate date = value.delivered.get(kind);
            out.writeBoolean(date != null); if (date != null) out.writeLong(date.toEpochDay());
        }
        out.flush(); return bytes.toByteArray();
    }

    private static State decode(byte[] bytes) throws Exception {
        if (bytes.length > 1024) throw new IllegalArgumentException("Invalid reminder state");
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes));
        if (in.readInt() != VERSION) throw new IllegalArgumentException("Unsupported reminder version");
        boolean record = bool(in); int recordMinute = in.readInt();
        boolean workout = bool(in); int workoutMinute = in.readInt();
        boolean mission = bool(in); int missionMinute = in.readInt();
        ReminderPolicy.Settings settings = new ReminderPolicy.Settings(record, recordMinute,
                workout, workoutMinute, mission, missionMinute);
        String marker = in.readUTF(); if (marker.isEmpty()) marker = null;
        ReminderPolicy.Snapshot snapshot = null;
        if (bool(in)) {
            snapshot = ReminderPolicy.Snapshot.empty(LocalDate.ofEpochDay(in.readLong()));
            boolean recordKnown = bool(in), hasRecord = bool(in);
            boolean aiWorkoutKnown = bool(in), hasAiWorkout = bool(in);
            boolean sharedWorkoutKnown = bool(in), hasSharedWorkout = bool(in);
            boolean missionKnown = bool(in), hasMission = bool(in);
            if (!recordKnown && hasRecord || !aiWorkoutKnown && hasAiWorkout
                    || !sharedWorkoutKnown && hasSharedWorkout || !missionKnown && hasMission) {
                throw new IllegalArgumentException("Unknown reminder snapshot");
            }
            if (recordKnown) snapshot = snapshot.withRecord(hasRecord);
            if (aiWorkoutKnown) snapshot = snapshot.withAiWorkout(hasAiWorkout);
            if (sharedWorkoutKnown) snapshot = snapshot.withSharedWorkout(hasSharedWorkout);
            if (missionKnown) snapshot = snapshot.withMission(hasMission);
        }
        EnumMap<ReminderPolicy.Kind, LocalDate> delivered = new EnumMap<>(ReminderPolicy.Kind.class);
        for (ReminderPolicy.Kind kind : ReminderPolicy.Kind.values()) {
            if (bool(in)) delivered.put(kind, LocalDate.ofEpochDay(in.readLong()));
        }
        if (in.available() != 0) throw new IllegalArgumentException("Unexpected reminder fields");
        return new State(settings, snapshot, marker, delivered);
    }

    private static boolean bool(DataInputStream in) throws Exception {
        byte value = in.readByte();
        if (value != 0 && value != 1) throw new IllegalArgumentException("Invalid reminder flag");
        return value == 1;
    }

    private static String encrypt(byte[] value, byte[] associatedData) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key(true)); cipher.updateAAD(associatedData);
        byte[] iv = cipher.getIV(), ciphertext = cipher.doFinal(value);
        return Base64.encodeToString(ByteBuffer.allocate(4 + iv.length + ciphertext.length)
                .putInt(iv.length).put(iv).put(ciphertext).array(), Base64.NO_WRAP);
    }

    private static byte[] decrypt(String value, byte[] associatedData) throws Exception {
        if (value.length() > MAX_CIPHERTEXT_CHARS) throw new IllegalArgumentException("Invalid encrypted reminder");
        ByteBuffer input = ByteBuffer.wrap(Base64.decode(value, Base64.NO_WRAP));
        if (input.remaining() < 4 || input.getInt() != 12 || input.remaining() < 12 + 16) {
            throw new IllegalArgumentException("Invalid encrypted reminder");
        }
        byte[] iv = new byte[12]; input.get(iv);
        byte[] ciphertext = new byte[input.remaining()]; input.get(ciphertext);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key(false), new GCMParameterSpec(128, iv));
        cipher.updateAAD(associatedData); return cipher.doFinal(ciphertext);
    }

    private static SecretKey key(boolean create) throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore"); store.load(null);
        SecretKey existing = (SecretKey) store.getKey(KEY_ALIAS, null);
        if (existing != null) return existing;
        if (!create) throw new IllegalStateException("Reminder key unavailable");
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true).build());
        return generator.generateKey();
    }

    private static void invalidateKey() throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore"); store.load(null);
        store.deleteEntry(KEY_ALIAS);
        if (store.containsAlias(KEY_ALIAS)) throw new IllegalStateException("Reminder key invalidation failed");
    }
}
