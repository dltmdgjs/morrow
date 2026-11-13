package com.daniel.health.morrow.reminders;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.SystemClock;
import android.service.notification.StatusBarNotification;
import android.util.Log;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.daniel.health.morrow.BuildConfig;
import com.daniel.health.morrow.remote.HealthGateway;
import com.daniel.health.morrow.remote.ReminderMemoryGateway;
import com.daniel.health.morrow.data.WorkoutPlans;
import com.daniel.health.morrow.data.CommunityWorkoutState;
import com.google.gson.JsonObject;
import com.google.gson.JsonArray;
import java.lang.reflect.Method;
import java.net.InetAddress;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.util.HashSet;
import java.util.Set;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

/** Actual platform notifications, isolated synthetic session, no Activities, AI or record writes. */
@RunWith(AndroidJUnit4.class)
public final class LocalReminderManagerTest {
    private static final long FIRST = 7719234561L, SECOND = 7719234562L;
    private final Set<String> ledgerKeys = new HashSet<>();
    private Context context;
    private MockWebServer server;
    private ReminderMemoryGateway fixture;
    private LocalReminderManager manager;
    private ReminderStore ledger;
    private NotificationManager notifications;
    private int chosenMinute;

    @Before public void useOnlyTheDisposablePackageAndSyntheticLocalSession() throws Exception {
        Context target = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("com.daniel.health.morrow.e2e", target.getPackageName());
        assertEquals("http://10.0.2.2:18090/", BuildConfig.API_BASE_URL);
        assertFalse(BuildConfig.MAPS_CONFIGURED); assertFalse(BuildConfig.GOOGLE_LOGIN_CONFIGURED);
        context = target;
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            // Revocation can kill the runner, so the parent restores this disposable-package grant externally.
            Log.i("MorrowReminderTest", "Granting POST_NOTIFICATIONS for isolated e2e tests; restore externally after the batch.");
            InstrumentationRegistry.getInstrumentation().getUiAutomation().grantRuntimePermission(
                    context.getPackageName(), Manifest.permission.POST_NOTIFICATIONS);
        }
        server = new MockWebServer(); server.enqueue(new MockResponse().setResponseCode(418));
        server.start(InetAddress.getByName("127.0.0.1"), 0);
        fixture = new ReminderMemoryGateway(server.url("/").newBuilder().host("127.0.0.1").build().toString());
        fixture.install();
        ledger = new ReminderStore(context, fixture.gateway.getBaseUrl());
        manager = LocalReminderManager.get(context); notifications = context.getSystemService(NotificationManager.class);
        ZonedDateTime now = ZonedDateTime.now(ReminderPolicy.ZONE);
        chosenMinute = Math.max(0, now.getHour() * 60 + now.getMinute() - 1);
        trackAccount();
    }

    @After public void cancelOnlyOwnedAlertsAndRemoveOnlySyntheticEntries() throws Exception {
        if (context == null || !"com.daniel.health.morrow.e2e".equals(context.getPackageName())) return;
        try {
            if (fixture != null) {
                fixture.clear(); if (manager != null) manager.synchronize();
                HealthGateway previous = fixture.previousGateway(); fixture.restore();
                if (previous != null && manager != null) manager.bind(previous);
            }
            SharedPreferences.Editor editor = context.getSharedPreferences("morrow_local_reminders_v1", Context.MODE_PRIVATE).edit();
            for (String key : ledgerKeys) editor.remove(key);
            assertTrue(editor.commit());
        } finally {
            if (server != null) {
                assertEquals("Local reminders must not call any API", 0, server.getRequestCount()); server.shutdown();
            }
        }
    }

    @Test public void defaultsAndTimeChangesDoNotOptInOrPostNotifications() {
        bind();
        assertTrue(manager.hasSession()); assertFalse(manager.settings().recordEnabled);
        assertFalse(manager.settings().workoutEnabled); assertFalse(manager.settings().missionEnabled);
        assertTrue(manager.setMinute(ReminderPolicy.Kind.RECORD, dueMinute()));
        assertFalse(manager.settings().recordEnabled);
        manager.receive(alarm(ReminderPolicy.Kind.RECORD, today()));
        assertAbsent(ReminderPolicy.Kind.RECORD);
    }

    @Test public void allowedRecordReminderPostsPrivateGenericNotificationAndDeduplicates() {
        bind(); enableRecord();
        Intent first = alarm(ReminderPolicy.Kind.RECORD, today()); manager.receive(first);
        StatusBarNotification posted = awaitNotification(ReminderPolicy.Kind.RECORD, true);
        assertEquals(Notification.VISIBILITY_PRIVATE, posted.getNotification().visibility);
        assertEquals("오늘 기록을 확인해 보세요.", posted.getNotification().extras.getCharSequence(Notification.EXTRA_TEXT).toString());
        assertNotNull(posted.getNotification().publicVersion);
        assertEquals("알림을 확인해 보세요.", posted.getNotification().publicVersion.extras.getCharSequence(Notification.EXTRA_TEXT).toString());
        assertNotNull(posted.getNotification().contentIntent);
        long postedAt = posted.getPostTime();
        assertEquals(today(), currentStored().delivered.get(ReminderPolicy.Kind.RECORD));
        manager.receive(first);
        assertEquals("Duplicate alarm must not repost", postedAt, awaitNotification(ReminderPolicy.Kind.RECORD, true).getPostTime());
    }

    @Test public void successfulRecordReceiptCancelsAndSuppressesTheSameDayReminder() {
        bind(); enableRecord(); manager.receive(alarm(ReminderPolicy.Kind.RECORD, today()));
        awaitNotification(ReminderPolicy.Kind.RECORD, true);
        LocalReminderManager.recordSaved(fixture.gateway, today());
        assertAbsent(ReminderPolicy.Kind.RECORD);
        assertTrue(currentStored().snapshot.recordKnown); assertTrue(currentStored().snapshot.hasRecord);
        manager.receive(alarm(ReminderPolicy.Kind.RECORD, today())); assertAbsent(ReminderPolicy.Kind.RECORD);
    }

    @Test public void workoutAndMissionRemindersRequireConfirmedPendingState() {
        bind(); assertTrue(manager.setMinute(ReminderPolicy.Kind.WORKOUT, dueMinute()));
        assertTrue(manager.setMinute(ReminderPolicy.Kind.MISSION, dueMinute()));
        assertTrue(manager.setEnabled(ReminderPolicy.Kind.WORKOUT, true));
        assertTrue(manager.setEnabled(ReminderPolicy.Kind.MISSION, true));
        manager.receive(alarm(ReminderPolicy.Kind.WORKOUT, today()));
        manager.receive(alarm(ReminderPolicy.Kind.MISSION, today()));
        assertAbsent(ReminderPolicy.Kind.WORKOUT); assertAbsent(ReminderPolicy.Kind.MISSION);
        assertTrue(currentStored().delivered.isEmpty());
    }

    @Test public void seededPendingPlansAndMissionsCanNotifyWithoutAnyNetworkCall() {
        ReminderPolicy.Settings settings = ReminderPolicy.Settings.defaults()
                .withEnabled(ReminderPolicy.Kind.WORKOUT, true).withMinute(ReminderPolicy.Kind.WORKOUT, dueMinute())
                .withEnabled(ReminderPolicy.Kind.MISSION, true).withMinute(ReminderPolicy.Kind.MISSION, dueMinute());
        HealthGateway.ReminderSession session = fixture.gateway.reminderSession();
        assertTrue(ledger.write(session.accountKey, ReminderStore.State.empty().withSettings(settings)
                .withSnapshot(session.sessionMarker, ReminderPolicy.Snapshot.empty(today())
                        .withAiWorkout(false).withSharedWorkout(true).withMission(true))));
        bind(); manager.receive(alarm(ReminderPolicy.Kind.WORKOUT, today()));
        manager.receive(alarm(ReminderPolicy.Kind.MISSION, today()));
        awaitNotification(ReminderPolicy.Kind.WORKOUT, true); awaitNotification(ReminderPolicy.Kind.MISSION, true);
        assertEquals(today(), currentStored().delivered.get(ReminderPolicy.Kind.WORKOUT));
        assertEquals(today(), currentStored().delivered.get(ReminderPolicy.Kind.MISSION));
    }

    @Test public void staleOtherAccountOtherSessionAndChangedTimeAlarmsAreIgnored() {
        bind(); enableRecord();
        manager.receive(alarm(ReminderPolicy.Kind.RECORD, today().minusDays(1)));
        manager.receive(alarm(ReminderPolicy.Kind.RECORD, today().plusDays(1)));
        manager.receive(alarm(ReminderPolicy.Kind.RECORD, today()).putExtra("reminderAccount", "other-account"));
        manager.receive(alarm(ReminderPolicy.Kind.RECORD, today()).putExtra("reminderSession", "old-session"));
        manager.receive(alarm(ReminderPolicy.Kind.RECORD, today()).putExtra("reminderMinute", (dueMinute() + 1) % 1440));
        assertAbsent(ReminderPolicy.Kind.RECORD); assertTrue(currentStored().delivered.isEmpty());
    }

    @Test public void disablingCancelsDisplayedAlertAndBlocksAlreadyScheduledDelivery() {
        bind(); enableRecord(); Intent old = alarm(ReminderPolicy.Kind.RECORD, today());
        manager.receive(old); awaitNotification(ReminderPolicy.Kind.RECORD, true);
        assertTrue(manager.setEnabled(ReminderPolicy.Kind.RECORD, false));
        assertAbsent(ReminderPolicy.Kind.RECORD); manager.receive(old); assertAbsent(ReminderPolicy.Kind.RECORD);
        assertFalse(manager.settings().recordEnabled);
    }

    @Test public void accountSwitchCancelsOldAlertsAndDoesNotInheritChoicesOrDestinations() throws Exception {
        bind(); enableRecord(); Intent old = alarm(ReminderPolicy.Kind.RECORD, today());
        manager.receive(old);android.app.PendingIntent oldTap=awaitNotification(ReminderPolicy.Kind.RECORD,true).getNotification().contentIntent;
        fixture.replaceAccount(SECOND, "other-reminder-session"); trackAccount();
        assertTrue(manager.hasSession()); assertFalse(manager.settings().recordEnabled);
        assertAbsent(ReminderPolicy.Kind.RECORD); assertNull(manager.consumeDestination(old));
        try { oldTap.send();fail("The old account's content PendingIntent must be invalidated, not reused"); }
        catch (android.app.PendingIntent.CanceledException expected) { }
        manager.receive(old); assertAbsent(ReminderPolicy.Kind.RECORD);
        fixture.replaceAccount(FIRST, "relogin-reminder-session"); trackAccount();
        assertTrue(manager.settings().recordEnabled);
        assertEquals(dueMinute(), manager.settings().recordMinute);
        assertNull("Re-login must discard the prior session snapshot", snapshotInManager());
    }

    @Test public void localLogoutAndExpiredSessionCancelAlertsWithoutRefreshingOrWritingRecords() {
        bind(); enableRecord(); Intent old = alarm(ReminderPolicy.Kind.RECORD, today());
        manager.receive(old); awaitNotification(ReminderPolicy.Kind.RECORD, true);
        fixture.clear(); assertFalse(manager.hasSession()); assertAbsent(ReminderPolicy.Kind.RECORD);
        assertFalse(manager.setEnabled(ReminderPolicy.Kind.RECORD, true)); assertNull(manager.consumeDestination(old));
        fixture.replaceAccount(FIRST, "session-to-expire"); assertTrue(manager.hasSession());
        fixture.expire(); assertFalse(manager.hasSession());
        manager.receive(old); assertAbsent(ReminderPolicy.Kind.RECORD);
    }

    @Test public void validDestinationIsConsumedOnceAndInvalidDatesAreNeverForwarded() {
        bind(); Intent intent = alarm(ReminderPolicy.Kind.RECORD, today());
        LocalReminderManager.Destination destination = manager.consumeDestination(intent);
        assertNotNull(destination); assertEquals(ReminderPolicy.Kind.RECORD, destination.kind); assertEquals(today(), destination.date);
        assertNull(manager.consumeDestination(intent));
        assertNull(manager.consumeDestination(alarm(ReminderPolicy.Kind.MISSION, today().minusDays(1))));
        assertNull(manager.consumeDestination(alarm(ReminderPolicy.Kind.RECORD, today().plusDays(1))));
        assertNull(manager.consumeDestination(alarm(ReminderPolicy.Kind.RECORD, today()).putExtra("reminderDate", "invalid")));
    }

    @Test public void completingAiPlansDoesNotErasePendingSharedPlansAndThenBothCanClear() {
        HealthGateway.ReminderSession session=fixture.gateway.reminderSession();
        assertTrue(ledger.write(session.accountKey,ReminderStore.State.empty().withSettings(
                ReminderPolicy.Settings.defaults().withEnabled(ReminderPolicy.Kind.WORKOUT,true))
                .withSnapshot(session.sessionMarker,ReminderPolicy.Snapshot.empty(today()).withAiWorkout(true).withSharedWorkout(true))));
        bind();JsonObject empty=new JsonObject();empty.addProperty("date",today().toString());empty.add("plans",new JsonArray());
        WorkoutPlans aiDone=WorkoutPlans.parse(empty);
        manager.capture(null,aiDone,null,null);
        assertFalse(currentStored().snapshot.hasPendingAiWorkout);assertTrue(currentStored().snapshot.hasPendingSharedWorkout);
        assertTrue(currentStored().snapshot.hasPendingWorkout);
        CommunityWorkoutState shared=new CommunityWorkoutState(new CommunityWorkoutState.Source(){
            public CommunityWorkoutState.Cancel load(LocalDate date,CommunityWorkoutState.Callback callback){throw new AssertionError("No background reads");}
            public CommunityWorkoutState.Cancel complete(long id,LocalDate date,CommunityWorkoutState.Callback callback){throw new AssertionError("No mutations");}
        },()->{},ignored->{},()->true,this::today);
        shared.date=today();shared.loaded=true;
        manager.capture(null,aiDone,null,shared);
        assertFalse(currentStored().snapshot.hasPendingWorkout);
    }

    @Test public void malformedDailyWeightIsUnknownNotEvidenceOfAnEmptyDay() {
        bind();enableRecord();JsonObject malformed=new JsonObject();malformed.addProperty("date",today().toString());
        malformed.add("foods",new JsonArray());malformed.add("exercises",new JsonArray());malformed.addProperty("weight","unavailable");
        manager.capture(malformed,null,null,null);
        assertFalse(currentStored().snapshot.recordKnown);
    }

    @Test public void futureTimeRegistersAnImmutableOsAlarmAndDisablingInvalidatesIt() throws Exception {
        bind();ZonedDateTime now=ZonedDateTime.now(ReminderPolicy.ZONE);
        int future=(now.getHour()*60+now.getMinute()+20)%1440;
        assertTrue(manager.setMinute(ReminderPolicy.Kind.RECORD,future));
        assertTrue(manager.setEnabled(ReminderPolicy.Kind.RECORD,true));
        Intent target=new Intent(context,ReminderReceiver.class).setAction(LocalReminderManager.ACTION)
                .setData(android.net.Uri.parse("morrow-reminder://local/RECORD"));
        android.app.PendingIntent scheduled=android.app.PendingIntent.getBroadcast(context,8300,target,
                android.app.PendingIntent.FLAG_NO_CREATE|android.app.PendingIntent.FLAG_IMMUTABLE);
        assertNotNull("The native scheduling path must create an OS PendingIntent",scheduled);
        if(Build.VERSION.SDK_INT>=31)assertTrue(scheduled.isImmutable());
        java.lang.reflect.Field field=LocalReminderManager.class.getDeclaredField("reservations");field.setAccessible(true);
        assertTrue(((java.util.Map<?,?>)field.get(manager)).containsKey(ReminderPolicy.Kind.RECORD));
        assertTrue(manager.setEnabled(ReminderPolicy.Kind.RECORD,false));
        try{scheduled.send();fail("Disabled alarms must be cancelled, not merely ignored on receipt");}
        catch(android.app.PendingIntent.CanceledException expected){}
        assertNull(android.app.PendingIntent.getBroadcast(context,8300,target,
                android.app.PendingIntent.FLAG_NO_CREATE|android.app.PendingIntent.FLAG_IMMUTABLE));
    }

    private void bind() { manager.bind(fixture.gateway); assertTrue(manager.notificationsAllowed()); }
    private void enableRecord() {
        assertTrue(manager.setMinute(ReminderPolicy.Kind.RECORD, dueMinute()));
        assertTrue(manager.setEnabled(ReminderPolicy.Kind.RECORD, true));
    }
    private LocalDate today() { return ZonedDateTime.now(ReminderPolicy.ZONE).toLocalDate(); }
    private int dueMinute() {
        return chosenMinute;
    }
    private Intent alarm(ReminderPolicy.Kind kind, LocalDate date) {
        HealthGateway.ReminderSession session = fixture.gateway.reminderSession(); assertNotNull(session);
        return new Intent(LocalReminderManager.ACTION).putExtra("reminderAccount", session.accountKey)
                .putExtra("reminderSession", session.sessionMarker).putExtra("reminderKind", kind.name())
                .putExtra("reminderDate", date.toString()).putExtra("reminderMinute", manager.settings().minute(kind));
    }
    private ReminderStore.State currentStored() { return ledger.read(fixture.gateway.reminderSession().accountKey); }
    private ReminderPolicy.Snapshot snapshotInManager() throws Exception {
        java.lang.reflect.Field field = LocalReminderManager.class.getDeclaredField("state"); field.setAccessible(true);
        return ((ReminderStore.State) field.get(manager)).snapshot;
    }
    private void trackAccount() throws Exception {
        Method entry = ReminderStore.class.getDeclaredMethod("entryKey", String.class); entry.setAccessible(true);
        ledgerKeys.add((String) entry.invoke(ledger, fixture.gateway.reminderSession().accountKey));
    }
    private void assertAbsent(ReminderPolicy.Kind kind) { awaitNotification(kind, false); }
    private StatusBarNotification awaitNotification(ReminderPolicy.Kind kind, boolean present) {
        long deadline = SystemClock.elapsedRealtime() + 3000;
        do {
            StatusBarNotification found = null;
            for (StatusBarNotification item : notifications.getActiveNotifications()) if (item.getId() == 8300 + kind.ordinal()) found = item;
            if (present == (found != null)) return found;
            SystemClock.sleep(30);
        } while (SystemClock.elapsedRealtime() < deadline);
        fail("Notification " + kind + " present=" + present); return null;
    }
}
