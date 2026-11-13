package com.daniel.health.morrow.reminders;

import android.content.Context;
import android.content.SharedPreferences;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.daniel.health.morrow.BuildConfig;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.ByteBuffer;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

/** Only synthetic scopes in the disposable package; no session, network, alarm or health writes. */
@RunWith(AndroidJUnit4.class)
public final class ReminderStoreTest {
    private static final LocalDate DATE = LocalDate.of(2026, 11, 14);
    private final Set<String> entries = new HashSet<>();
    private Context context;
    private SharedPreferences preferences;
    private ReminderStore store;
    private String account, otherAccount, origin;

    @Before public void isolateReminderLedgerEntries() {
        Context target = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("com.daniel.health.morrow.e2e", target.getPackageName());
        assertEquals("http://10.0.2.2:18090/", BuildConfig.API_BASE_URL);
        assertFalse(BuildConfig.MAPS_CONFIGURED); assertFalse(BuildConfig.GOOGLE_LOGIN_CONFIGURED);
        context = target;
        account = "synthetic-" + UUID.randomUUID(); otherAccount = "synthetic-" + UUID.randomUUID();
        origin = "https://" + UUID.randomUUID() + ".example.test/";
        preferences = context.getSharedPreferences("morrow_local_reminders_v1", Context.MODE_PRIVATE);
        store = new ReminderStore(context, origin);
    }

    @After public void removeOnlyEntriesCreatedByThisTest() {
        if (preferences == null) return;
        SharedPreferences.Editor editor = preferences.edit();
        for (String entry : entries) editor.remove(entry);
        assertTrue(editor.commit());
    }

    @Test public void encryptedRoundTripRetainsSettingsMinimalSnapshotAndDeduplication() throws Exception {
        ReminderPolicy.Settings settings = settings();
        ReminderPolicy.Snapshot snapshot = ReminderPolicy.Snapshot.empty(DATE)
                .withRecord(true).withAiWorkout(true).withSharedWorkout(false).withMission(false);
        ReminderStore.State value = ReminderStore.State.empty().withSettings(settings)
                .withSnapshot("synthetic-session", snapshot).withDelivered(ReminderPolicy.Kind.RECORD, DATE);
        write(store, account, value);
        ReminderStore.State restored = new ReminderStore(context, origin).read(account);
        assertSettings(restored.settings, true, 1234, true, 1111, false, 1001);
        assertEquals("synthetic-session", restored.sessionMarker);
        assertEquals(DATE, restored.snapshot.date);
        assertTrue(restored.snapshot.recordKnown); assertTrue(restored.snapshot.hasRecord);
        assertTrue(restored.snapshot.workoutKnown); assertTrue(restored.snapshot.hasPendingWorkout);
        assertTrue(restored.snapshot.aiWorkoutKnown); assertTrue(restored.snapshot.hasPendingAiWorkout);
        assertTrue(restored.snapshot.sharedWorkoutKnown); assertFalse(restored.snapshot.hasPendingSharedWorkout);
        assertTrue(restored.snapshot.missionKnown); assertFalse(restored.snapshot.hasPendingMission);
        assertEquals(DATE, restored.delivered.get(ReminderPolicy.Kind.RECORD));
        String ciphertext = preferences.getString(entry(store, account), null);
        assertNotNull(ciphertext);
        for (String absent : new String[]{account, origin, "synthetic-session", "2026-11-14", "recordEnabled"}) {
            assertFalse(ciphertext.contains(absent));
        }
        assertTrue(entry(store, account).matches("[0-9a-f]{64}"));
    }

    @Test public void preferencesAndApiOriginsCannotBleedBetweenAccounts() throws Exception {
        write(store, account, ReminderStore.State.empty().withSettings(settings()));
        assertDisabled(store.read(otherAccount));
        ReminderStore otherOrigin = new ReminderStore(context, origin + "another/");
        assertDisabled(otherOrigin.read(account));
        write(otherOrigin, account, ReminderStore.State.empty());
        assertTrue(store.read(account).settings.recordEnabled);
        assertDisabled(otherOrigin.read(account));
        assertTrue(preferences.edit().putString(entry(store, otherAccount),
                preferences.getString(entry(store, account), null)).commit());
        assertDisabled(store.read(otherAccount));
        assertTrue(preferences.edit().putString(entry(otherOrigin, account),
                preferences.getString(entry(store, account), null)).commit());
        assertDisabled(otherOrigin.read(account));
    }

    @Test public void originCanonicalizationKeepsSameHostButDoesNotCollapseBasePaths() throws Exception {
        write(store, account, ReminderStore.State.empty().withSettings(settings()));
        String upper = origin.replace(".example.test/", ".EXAMPLE.TEST:443/");
        assertTrue(new ReminderStore(context, upper).read(account).settings.recordEnabled);
        assertDisabled(new ReminderStore(context, origin + "api/").read(account));
        assertDisabled(new ReminderStore(context, origin.replace("https://", "http://")).read(account));
    }

    @Test public void sameAccountReloginKeepsChoicesNotThePriorSessionSnapshot() throws Exception {
        ReminderStore.State before = ReminderStore.State.empty().withSettings(settings())
                .withSnapshot("old-session", ReminderPolicy.Snapshot.empty(DATE).withWorkout(true))
                .withDelivered(ReminderPolicy.Kind.WORKOUT, DATE);
        write(store, account, before);
        ReminderStore.State sameSession = store.read(account).forSession("old-session");
        assertNotNull(sameSession.snapshot);
        ReminderStore.State nextSession = store.read(account).forSession("new-session");
        assertNull(nextSession.snapshot); assertTrue(nextSession.settings.workoutEnabled);
        assertEquals(DATE, nextSession.delivered.get(ReminderPolicy.Kind.WORKOUT));
        write(store, account, nextSession);
        ReminderStore.State restored = new ReminderStore(context, origin).read(account);
        assertNull(restored.snapshot); assertEquals("new-session", restored.sessionMarker);
        assertEquals(DATE, restored.delivered.get(ReminderPolicy.Kind.WORKOUT));
    }

    @Test public void sourceSpecificCompletionKeepsTheOtherPendingPlanAcrossRecreation() throws Exception {
        ReminderPolicy.Snapshot both = ReminderPolicy.Snapshot.empty(DATE)
                .withAiWorkout(true).withSharedWorkout(true);
        write(store, account, ReminderStore.State.empty().withSettings(settings())
                .withSnapshot("source-session", both));
        ReminderStore.State before = new ReminderStore(context, origin).read(account);
        write(store, account, before.withSnapshot("source-session", before.snapshot.withAiWorkout(false)));
        ReminderStore.State afterAiCompletion = new ReminderStore(context, origin).read(account);
        assertFalse(afterAiCompletion.snapshot.hasPendingAiWorkout);
        assertTrue(afterAiCompletion.snapshot.hasPendingSharedWorkout);
        assertTrue(afterAiCompletion.snapshot.hasPendingWorkout);
        write(store, account, afterAiCompletion.withSnapshot("source-session",
                afterAiCompletion.snapshot.withSharedWorkout(false)));
        ReminderPolicy.Snapshot completed = new ReminderStore(context, origin).read(account).snapshot;
        assertTrue(completed.aiWorkoutKnown); assertTrue(completed.sharedWorkoutKnown);
        assertFalse(completed.hasPendingWorkout);
    }

    @Test public void unknownSourceRemainsUnknownWhileKnownPendingSourceIsRetained() throws Exception {
        ReminderPolicy.Snapshot onlyShared = ReminderPolicy.Snapshot.empty(DATE).withSharedWorkout(true);
        write(store, account, ReminderStore.State.empty().withSnapshot("one-source", onlyShared));
        ReminderPolicy.Snapshot restored = new ReminderStore(context, origin).read(account).snapshot;
        assertFalse(restored.aiWorkoutKnown); assertFalse(restored.hasPendingAiWorkout);
        assertTrue(restored.sharedWorkoutKnown); assertTrue(restored.hasPendingSharedWorkout);
        assertTrue(restored.workoutKnown); assertTrue(restored.hasPendingWorkout);
    }

    @Test public void pendingFlagCannotBeAttachedToAnUnknownWorkoutSource() throws Exception {
        String marker = "source-validation";
        ReminderPolicy.Snapshot snapshot = ReminderPolicy.Snapshot.empty(DATE)
                .withAiWorkout(true).withSharedWorkout(true);
        byte[] valid = encoded(ReminderStore.State.empty().withSettings(settings()).withSnapshot(marker, snapshot));
        int snapshotFlags = 4 + 3 * (1 + 4) + 2 + marker.length() + 1 + 8;
        for (int knownOffset : new int[]{2, 4}) {
            byte[] invalid = valid.clone(); invalid[snapshotFlags + knownOffset] = 0;
            putEncrypted(invalid); assertDisabled(store.read(account));
        }
    }

    @Test public void missingWrongTypeTamperedAndOversizedValuesFailClosed() throws Exception {
        assertDisabled(store.read(account)); String entry = entry(store, account);
        assertTrue(preferences.edit().putInt(entry, 1).commit()); assertDisabled(store.read(account));
        assertTrue(preferences.edit().putString(entry, "not encrypted").commit()); assertDisabled(store.read(account));
        char[] oversized = new char[2049]; Arrays.fill(oversized, 'A');
        assertTrue(preferences.edit().putString(entry, new String(oversized)).commit()); assertDisabled(store.read(account));
        write(store, account, ReminderStore.State.empty().withSettings(settings()));
        String valid = preferences.getString(entry, null);
        char changed = valid.charAt(30) == 'A' ? 'B' : 'A';
        assertTrue(preferences.edit().putString(entry, valid.substring(0, 30) + changed + valid.substring(31)).commit());
        assertDisabled(store.read(account));
    }

    @Test public void unsupportedFormatInvalidMinutesFlagsTruncationAndExtraFieldsFailClosed() throws Exception {
        byte[] valid = encoded(ReminderStore.State.empty().withSettings(settings()));
        byte[] version = valid.clone(); ByteBuffer.wrap(version).putInt(0, 99);
        byte[] minute = valid.clone(); ByteBuffer.wrap(minute).putInt(5, 1440);
        byte[] flag = valid.clone(); flag[4] = 2;
        for (byte[] malformed : new byte[][]{version, minute, flag, Arrays.copyOf(valid, 7), Arrays.copyOf(valid, valid.length + 1)}) {
            putEncrypted(malformed); assertDisabled(store.read(account));
        }
    }

    @Test public void stateOwnsItsDeliveredMapAndNeverAttachesUnscopedSnapshots() {
        EnumMap<ReminderPolicy.Kind, LocalDate> external = new EnumMap<>(ReminderPolicy.Kind.class);
        external.put(ReminderPolicy.Kind.RECORD, DATE);
        ReminderStore.State state = new ReminderStore.State(settings(), null, null, external);
        external.clear(); assertEquals(DATE, state.delivered.get(ReminderPolicy.Kind.RECORD));
        try { state.delivered.clear(); fail("Delivered history must be immutable"); }
        catch (UnsupportedOperationException expected) { }
        try { new ReminderStore.State(settings(), ReminderPolicy.Snapshot.empty(DATE), null, null); fail("Missing session scope"); }
        catch (IllegalArgumentException expected) { }
    }

    @Test public void failedSettingsWriteTombstonesOnlyThisEntryWithoutTouchingOtherScopes() throws Exception {
        write(store, account, ReminderStore.State.empty().withSettings(settings()));
        write(store, otherAccount, ReminderStore.State.empty().withSettings(settings()));
        rejectFirstCommit(store);
        assertFalse(store.write(account, ReminderStore.State.empty()));
        assertDisabled(new ReminderStore(context, origin).read(account));
        assertEquals("", preferences.getString(entry(store, account), null));
        assertTrue(new ReminderStore(context, origin).read(otherAccount).settings.recordEnabled);
    }

    private ReminderPolicy.Settings settings() { return new ReminderPolicy.Settings(true, 1234, true, 1111, false, 1001); }
    private void write(ReminderStore target, String account, ReminderStore.State value) throws Exception {
        entry(target, account); assertTrue(target.write(account, value));
    }
    private String entry(ReminderStore target, String account) throws Exception {
        Method method = ReminderStore.class.getDeclaredMethod("entryKey", String.class); method.setAccessible(true);
        String key = (String) method.invoke(target, account); entries.add(key); return key;
    }
    private byte[] encoded(ReminderStore.State value) throws Exception {
        Method method = ReminderStore.class.getDeclaredMethod("encode", ReminderStore.State.class); method.setAccessible(true);
        return (byte[]) method.invoke(null, value);
    }
    private void putEncrypted(byte[] plain) throws Exception {
        Method associated = ReminderStore.class.getDeclaredMethod("associatedData", String.class); associated.setAccessible(true);
        Method encrypt = ReminderStore.class.getDeclaredMethod("encrypt", byte[].class, byte[].class); encrypt.setAccessible(true);
        String encrypted = (String) encrypt.invoke(null, plain, associated.invoke(store, account));
        assertTrue(preferences.edit().putString(entry(store, account), encrypted).commit());
    }
    private void rejectFirstCommit(ReminderStore target) throws Exception {
        Field field = ReminderStore.class.getDeclaredField("preferences"); field.setAccessible(true);
        SharedPreferences real = (SharedPreferences) field.get(target); AtomicInteger commits = new AtomicInteger();
        SharedPreferences proxy = (SharedPreferences) Proxy.newProxyInstance(SharedPreferences.class.getClassLoader(),
                new Class<?>[]{SharedPreferences.class}, (ignored, method, args) -> {
                    if (method.getName().equals("edit")) {
                        SharedPreferences.Editor editor = real.edit();
                        return Proxy.newProxyInstance(SharedPreferences.Editor.class.getClassLoader(),
                                new Class<?>[]{SharedPreferences.Editor.class}, (editorProxy, edit, values) -> {
                                    if (edit.getName().equals("commit") && commits.incrementAndGet() == 1) return false;
                                    Object result = invoke(edit, editor, values);
                                    return result == editor ? editorProxy : result;
                                });
                    }
                    return invoke(method, real, args);
                });
        field.set(target, proxy);
    }
    private static Object invoke(Method method, Object target, Object[] args) throws Throwable {
        try { return method.invoke(target, args); }
        catch (InvocationTargetException failure) { throw failure.getCause(); }
    }
    private static void assertDisabled(ReminderStore.State value) {
        assertFalse(value.settings.recordEnabled); assertFalse(value.settings.workoutEnabled); assertFalse(value.settings.missionEnabled);
        assertNull(value.snapshot); assertNull(value.sessionMarker); assertTrue(value.delivered.isEmpty());
    }
    private static void assertSettings(ReminderPolicy.Settings value, boolean record, int recordMinute,
            boolean workout, int workoutMinute, boolean mission, int missionMinute) {
        assertEquals(record, value.recordEnabled); assertEquals(recordMinute, value.recordMinute);
        assertEquals(workout, value.workoutEnabled); assertEquals(workoutMinute, value.workoutMinute);
        assertEquals(mission, value.missionEnabled); assertEquals(missionMinute, value.missionMinute);
    }
}
