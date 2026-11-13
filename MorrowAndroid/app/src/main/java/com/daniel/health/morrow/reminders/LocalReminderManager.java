package com.daniel.health.morrow.reminders;

import android.Manifest;
import android.app.AlarmManager;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;
import com.daniel.health.morrow.LiveActivity;
import com.daniel.health.morrow.R;
import com.daniel.health.morrow.data.CommunityWorkoutState;
import com.daniel.health.morrow.data.MissionCollection;
import com.daniel.health.morrow.data.WorkoutPlans;
import com.daniel.health.morrow.remote.HealthGateway;
import com.google.gson.JsonObject;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.util.EnumMap;
import java.util.Objects;

/** Device-only reminders. No network, record writes, mission generation, or Firebase dependency. */
public final class LocalReminderManager {
    static final String ACTION = "com.daniel.health.morrow.REMIND";
    private static final String ACCOUNT = "reminderAccount", SESSION = "reminderSession";
    private static final String KIND = "reminderKind", DATE = "reminderDate", MINUTE = "reminderMinute";
    private static volatile LocalReminderManager instance;
    private final Context context;
    private final EnumMap<ReminderPolicy.Kind, Long> reservations = new EnumMap<>(ReminderPolicy.Kind.class);
    private HealthGateway gateway;
    private HealthGateway.ReminderSession active;
    private ReminderStore store;
    private ReminderStore.State state = ReminderStore.State.empty();
    private Runnable stopObserving;
    private boolean storageFailed;

    private LocalReminderManager(Context context) { this.context = context.getApplicationContext(); }

    public static LocalReminderManager get(Context context) {
        if (instance == null) synchronized (LocalReminderManager.class) {
            if (instance == null) instance = new LocalReminderManager(context);
        }
        return instance;
    }

    /** Called after gateway construction. Binding a different API environment cancels old intents. */
    public synchronized void bind(HealthGateway source) {
        if (gateway == source) return;
        if (stopObserving != null) stopObserving.run();
        cancelAll(); gateway = source; active = null; storageFailed = false;
        store = new ReminderStore(context, source.getBaseUrl());
        stopObserving = source.observeSession(this::synchronize);
        synchronize();
    }

    public synchronized boolean hasSession() { return current() != null; }

    public synchronized ReminderPolicy.Settings settings() {
        reconcile(); return active == null || storageFailed ? ReminderPolicy.Settings.defaults() : state.settings;
    }

    public boolean notificationsAllowed() {
        return (Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(context,
                Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)
                && NotificationManagerCompat.from(context).areNotificationsEnabled();
    }

    public synchronized boolean setEnabled(ReminderPolicy.Kind kind, boolean enabled) {
        reconcile();
        if (active == null || enabled && !notificationsAllowed()) return false;
        if (!save(state.withSettings(state.settings.withEnabled(kind, enabled)))) return false;
        if (!enabled) cancel(kind, true);
        synchronize(); return true;
    }

    public synchronized boolean setMinute(ReminderPolicy.Kind kind, int minute) {
        reconcile();
        if (active == null) return false;
        if (!save(state.withSettings(state.settings.withMinute(kind, minute)))) return false;
        cancel(kind, true); synchronize(); return true;
    }

    public synchronized void synchronize() {
        reconcile();
        if (active == null || storageFailed || !enabled() || !notificationsAllowed()) { cancelAll(); return; }
        channels();
        ZonedDateTime now = ZonedDateTime.now(ReminderPolicy.ZONE);
        for (ReminderPolicy.Kind kind : ReminderPolicy.Kind.values()) {
            if (!ReminderPolicy.eligible(kind, state.settings, state.snapshot, now.toLocalDate())) cancelNotification(kind);
            ZonedDateTime next = ReminderPolicy.next(kind, state.settings, state.snapshot, now);
            if (next != null && next.toLocalDate().equals(state.delivered.get(kind))) {
                next = kind == ReminderPolicy.Kind.RECORD ? next.plusDays(1) : null;
            }
            if (next == null || next.toInstant().toEpochMilli() >= active.expiresAt) { cancel(kind, false); continue; }
            long at = next.toInstant().toEpochMilli();
            if (Objects.equals(reservations.get(kind), at)) continue;
            AlarmManager alarms = context.getSystemService(AlarmManager.class);
            try {
                if (alarms == null) { cancel(kind, false); continue; }
                PendingIntent intent = PendingIntent.getBroadcast(context, requestCode(kind), alarmIntent(kind, next.toLocalDate()),
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
                // Intentionally inexact. No exact-alarm access, wake lock or always-running service.
                alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent);
                reservations.put(kind, at);
            } catch (RuntimeException unavailable) { cancel(kind, false); }
        }
    }

    /** Cache only already-confirmed foreground reads, not quantities, text, weights or credentials. */
    public synchronized void capture(JsonObject record, WorkoutPlans plans, MissionCollection missions,
                                     CommunityWorkoutState community) {
        reconcile(); if (active == null || storageFailed || !enabled()) return;
        LocalDate today = LocalDate.now(ReminderPolicy.ZONE);
        ReminderPolicy.Snapshot snapshot = state.snapshot != null && today.equals(state.snapshot.date)
                ? state.snapshot : ReminderPolicy.Snapshot.empty(today);
        try {
            if (record != null && record.has("date") && today.toString().equals(record.get("date").getAsString())
                    && record.has("foods") && record.get("foods").isJsonArray()
                    && record.has("exercises") && record.get("exercises").isJsonArray() && record.has("weight")
                    && (record.get("weight").isJsonNull() || record.get("weight").isJsonObject())) {
                snapshot = snapshot.withRecord(record.getAsJsonArray("foods").size() > 0
                        || record.getAsJsonArray("exercises").size() > 0 || record.get("weight").isJsonObject());
            }
        } catch (RuntimeException malformed) { /* Unknown does not mean zero records. */ }
        boolean aiKnown = plans != null && today.equals(plans.date);
        boolean sharedKnown = community != null && community.loaded && today.equals(community.date);
        if (aiKnown) snapshot = snapshot.withAiWorkout(plans.completedCount < plans.totalCount);
        if (sharedKnown) snapshot = snapshot.withSharedWorkout(community.items.stream().anyMatch(item -> !item.completed));
        if (missions != null && today.toString().equals(missions.missionDate))
            snapshot = snapshot.withMission(!missions.isPending() && missions.completedCount < missions.totalCount);
        if (!sameSnapshot(state.snapshot, snapshot)) {
            if (!save(state.withSnapshot(active.sessionMarker, snapshot))) return;
        }
        synchronize();
    }

    /** Successful record receipts may arrive before the subsequent daily GET. */
    public static void recordSaved(HealthGateway owner, LocalDate date) {
        LocalReminderManager manager = instance;
        if (manager != null) manager.rememberRecord(owner, date);
    }

    private synchronized void rememberRecord(HealthGateway owner, LocalDate date) {
        if (gateway != owner || !LocalDate.now(ReminderPolicy.ZONE).equals(date)) return;
        reconcile(); if (active == null || storageFailed || !state.settings.recordEnabled) return;
        ReminderPolicy.Snapshot snapshot = state.snapshot != null && date.equals(state.snapshot.date)
                ? state.snapshot : ReminderPolicy.Snapshot.empty(date);
        if (save(state.withSnapshot(active.sessionMarker, snapshot.withRecord(true)))) { cancel(ReminderPolicy.Kind.RECORD, true); synchronize(); }
    }

    /** Called only by the non-exported receiver. It never opens the network or refreshes a session. */
    synchronized void receive(Intent intent) {
        reconcile();
        ReminderPolicy.Kind kind = kind(intent);
        if (kind == null || active == null || storageFailed || !matches(intent) || !notificationsAllowed()) { synchronize(); return; }
        LocalDate date = day(intent);
        if (date == null || intent.getIntExtra(MINUTE, -1) != state.settings.minute(kind)
                || !ReminderPolicy.canDeliver(kind, state.settings, state.snapshot, date,
                        ZonedDateTime.now(ReminderPolicy.ZONE), state.delivered.get(kind))) { synchronize(); return; }
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        channels();
        NotificationChannel channel = manager == null ? null : manager.getNotificationChannel(channelId(kind));
        if (channel == null || channel.getImportance() == NotificationManager.IMPORTANCE_NONE) { synchronize(); return; }
        // Persist dedup BEFORE posting; a crash must not cause duplicate daily reminders.
        if (!save(state.withDelivered(kind, date))) return;
        if (!matches(intent)) { cancelAll(); return; }
        Intent destination = destinationIntent(kind, date);
        PendingIntent content = PendingIntent.getActivity(context, requestCode(kind), destination,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        NotificationCompat.Builder publicView = new NotificationCompat.Builder(context, channelId(kind))
                .setSmallIcon(R.drawable.ic_notification_morrow).setContentTitle("morrow").setContentText("알림을 확인해 보세요.");
        android.app.Notification notification = new NotificationCompat.Builder(context, channelId(kind))
                .setSmallIcon(R.drawable.ic_notification_morrow).setContentTitle("morrow").setContentText(message(kind))
                .setAutoCancel(true).setOnlyAlertOnce(true).setCategory(NotificationCompat.CATEGORY_REMINDER)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setPublicVersion(publicView.build())
                .setContentIntent(content).build();
        try { manager.notify(requestCode(kind), notification); }
        catch (RuntimeException revoked) { /* Runtime permission may have changed after the check. */ }
        reservations.remove(kind); synchronize();
    }

    public static final class Destination {
        public final ReminderPolicy.Kind kind;
        public final LocalDate date;
        Destination(ReminderPolicy.Kind kind, LocalDate date) { this.kind = kind; this.date = date; }
    }

    /** A stale notification is never forwarded through login into a different account/session. */
    public synchronized Destination consumeDestination(Intent intent) {
        reconcile(); ReminderPolicy.Kind kind = kind(intent); LocalDate date = day(intent);
        LocalDate today = LocalDate.now(ReminderPolicy.ZONE);
        boolean valid = kind != null && date != null && !date.isAfter(today)
                && (kind == ReminderPolicy.Kind.RECORD || date.equals(today)) && matches(intent);
        if (intent != null) { intent.removeExtra(ACCOUNT); intent.removeExtra(SESSION); intent.removeExtra(KIND); intent.removeExtra(DATE); intent.removeExtra(MINUTE); }
        if (!valid) return null;
        cancelNotification(kind); return new Destination(kind, date);
    }

    private HealthGateway.ReminderSession current() { return gateway == null ? null : gateway.reminderSession(); }

    private void reconcile() {
        HealthGateway.ReminderSession current = current();
        if (current == null) {
            if (active != null) cancelAll(); active = null; state = ReminderStore.State.empty(); return;
        }
        if (active == null || !current.accountKey.equals(active.accountKey) || !current.sessionMarker.equals(active.sessionMarker)) {
            cancelAll(); active = current; storageFailed = false;
            ReminderStore.State stored = store.read(current.accountKey);
            state = stored.forSession(current.sessionMarker);
        } else active = current;
    }

    private boolean enabled() { return state.settings.recordEnabled || state.settings.workoutEnabled || state.settings.missionEnabled; }

    private boolean save(ReminderStore.State next) {
        if (active == null || !store.write(active.accountKey, next)) {
            storageFailed = true; state = ReminderStore.State.empty(); cancelAll(); return false;
        }
        state = next; storageFailed = false; return true;
    }

    private boolean matches(Intent intent) {
        HealthGateway.ReminderSession current = current();
        return intent != null && current != null && current.accountKey.equals(intent.getStringExtra(ACCOUNT))
                && current.sessionMarker.equals(intent.getStringExtra(SESSION));
    }

    private Intent alarmIntent(ReminderPolicy.Kind kind, LocalDate date) {
        return scope(new Intent(context, ReminderReceiver.class).setAction(ACTION)
                .setData(Uri.parse("morrow-reminder://local/" + kind.name())), kind, date);
    }

    private Intent destinationIntent(ReminderPolicy.Kind kind, LocalDate date) {
        return scope(new Intent(context, LiveActivity.class).setAction(ACTION)
                .setData(Uri.parse("morrow-reminder://open/" + kind.name()))
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP), kind, date);
    }

    private Intent scope(Intent intent, ReminderPolicy.Kind kind, LocalDate date) {
        return intent.putExtra(ACCOUNT, active.accountKey).putExtra(SESSION, active.sessionMarker)
                .putExtra(KIND, kind.name()).putExtra(DATE, date.toString()).putExtra(MINUTE, state.settings.minute(kind));
    }

    private static ReminderPolicy.Kind kind(Intent intent) {
        try { return intent != null && ACTION.equals(intent.getAction()) ? ReminderPolicy.Kind.valueOf(intent.getStringExtra(KIND)) : null; }
        catch (RuntimeException invalid) { return null; }
    }
    private static LocalDate day(Intent intent) {
        try { return intent == null ? null : LocalDate.parse(intent.getStringExtra(DATE)); }
        catch (RuntimeException invalid) { return null; }
    }
    private static int requestCode(ReminderPolicy.Kind kind) { return 8300 + kind.ordinal(); }
    private static String channelId(ReminderPolicy.Kind kind) { return "morrow-local-" + kind.name().toLowerCase(java.util.Locale.ROOT); }
    private static String message(ReminderPolicy.Kind kind) {
        switch (kind) {
            case WORKOUT: return "오늘 운동 계획을 확인해 보세요.";
            case MISSION: return "오늘 미션을 확인해 보세요.";
            default: return "오늘 기록을 확인해 보세요.";
        }
    }
    private void channels() {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager == null) return;
        for (ReminderPolicy.Kind kind : ReminderPolicy.Kind.values()) {
            String name = kind == ReminderPolicy.Kind.RECORD ? "기록 알림" : kind == ReminderPolicy.Kind.WORKOUT ? "운동 계획 알림" : "미션 알림";
            NotificationChannel channel = new NotificationChannel(channelId(kind), name, NotificationManager.IMPORTANCE_DEFAULT);
            channel.setDescription("직접 설정한 시간에 이 기기에서 보내는 알림");
            channel.setLockscreenVisibility(android.app.Notification.VISIBILITY_PRIVATE);
            manager.createNotificationChannel(channel);
        }
    }
    private void cancelNotification(ReminderPolicy.Kind kind) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager != null) manager.cancel(requestCode(kind));
        // A cancelled account's immutable content token must not later be updated for another account.
        Intent target = new Intent(context, LiveActivity.class).setAction(ACTION)
                .setData(Uri.parse("morrow-reminder://open/" + kind.name()));
        PendingIntent content = PendingIntent.getActivity(context, requestCode(kind), target,
                PendingIntent.FLAG_NO_CREATE | PendingIntent.FLAG_IMMUTABLE);
        if (content != null) content.cancel();
    }
    private void cancel(ReminderPolicy.Kind kind, boolean notification) {
        Intent intent = new Intent(context, ReminderReceiver.class).setAction(ACTION)
                .setData(Uri.parse("morrow-reminder://local/" + kind.name()));
        PendingIntent pending = PendingIntent.getBroadcast(context, requestCode(kind), intent,
                PendingIntent.FLAG_NO_CREATE | PendingIntent.FLAG_IMMUTABLE);
        if (pending != null) {
            AlarmManager alarms = context.getSystemService(AlarmManager.class);
            if (alarms != null) alarms.cancel(pending);
            pending.cancel();
        }
        reservations.remove(kind); if (notification) cancelNotification(kind);
    }
    private void cancelAll() { for (ReminderPolicy.Kind kind : ReminderPolicy.Kind.values()) cancel(kind, true); }

    private static boolean sameSnapshot(ReminderPolicy.Snapshot a, ReminderPolicy.Snapshot b) {
        return a != null && b != null && a.date.equals(b.date) && a.recordKnown == b.recordKnown
                && a.hasRecord == b.hasRecord && a.aiWorkoutKnown == b.aiWorkoutKnown && a.hasPendingAiWorkout == b.hasPendingAiWorkout
                && a.sharedWorkoutKnown == b.sharedWorkoutKnown && a.hasPendingSharedWorkout == b.hasPendingSharedWorkout
                && a.missionKnown == b.missionKnown && a.hasPendingMission == b.hasPendingMission;
    }
}
