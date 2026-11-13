package com.daniel.health.morrow.reminders;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Objects;

/** Pure scheduling decisions. Never reads a record, creates a mission, or contacts a server. */
public final class ReminderPolicy {
    public static final ZoneId ZONE = ZoneId.of("Asia/Seoul");

    public enum Kind { RECORD, WORKOUT, MISSION }

    private ReminderPolicy() { }

    /** Explicit, device-local opt-in. Enabling one category never enables another. */
    public static final class Settings {
        public final boolean recordEnabled, workoutEnabled, missionEnabled;
        public final int recordMinute, workoutMinute, missionMinute;

        public Settings(boolean recordEnabled, int recordMinute, boolean workoutEnabled,
                        int workoutMinute, boolean missionEnabled, int missionMinute) {
            checkMinute(recordMinute); checkMinute(workoutMinute); checkMinute(missionMinute);
            this.recordEnabled = recordEnabled; this.recordMinute = recordMinute;
            this.workoutEnabled = workoutEnabled; this.workoutMinute = workoutMinute;
            this.missionEnabled = missionEnabled; this.missionMinute = missionMinute;
        }

        public static Settings defaults() {
            return new Settings(false, 21 * 60, false, 19 * 60, false, 20 * 60);
        }

        public boolean enabled(Kind kind) {
            switch (Objects.requireNonNull(kind)) {
                case RECORD: return recordEnabled;
                case WORKOUT: return workoutEnabled;
                case MISSION: return missionEnabled;
                default: throw new IllegalArgumentException("Unknown reminder category");
            }
        }

        public int minute(Kind kind) {
            switch (Objects.requireNonNull(kind)) {
                case RECORD: return recordMinute;
                case WORKOUT: return workoutMinute;
                case MISSION: return missionMinute;
                default: throw new IllegalArgumentException("Unknown reminder category");
            }
        }

        public Settings withEnabled(Kind kind, boolean enabled) {
            Objects.requireNonNull(kind);
            return new Settings(kind == Kind.RECORD ? enabled : recordEnabled, recordMinute,
                    kind == Kind.WORKOUT ? enabled : workoutEnabled, workoutMinute,
                    kind == Kind.MISSION ? enabled : missionEnabled, missionMinute);
        }

        public Settings withMinute(Kind kind, int minute) {
            Objects.requireNonNull(kind); checkMinute(minute);
            return new Settings(recordEnabled, kind == Kind.RECORD ? minute : recordMinute,
                    workoutEnabled, kind == Kind.WORKOUT ? minute : workoutMinute,
                    missionEnabled, kind == Kind.MISSION ? minute : missionMinute);
        }

        @Override public boolean equals(Object other) {
            if (!(other instanceof Settings)) return false;
            Settings value = (Settings) other;
            return recordEnabled == value.recordEnabled && recordMinute == value.recordMinute
                    && workoutEnabled == value.workoutEnabled && workoutMinute == value.workoutMinute
                    && missionEnabled == value.missionEnabled && missionMinute == value.missionMinute;
        }

        @Override public int hashCode() {
            return Objects.hash(recordEnabled, recordMinute, workoutEnabled, workoutMinute,
                    missionEnabled, missionMinute);
        }
    }

    /** Only completion flags for one day; names, quantities, weight and nutrition are not needed. */
    public static final class Snapshot {
        public final LocalDate date;
        public final boolean recordKnown, hasRecord, workoutKnown, hasPendingWorkout,
                aiWorkoutKnown, hasPendingAiWorkout, sharedWorkoutKnown, hasPendingSharedWorkout,
                missionKnown, hasPendingMission;

        private Snapshot(LocalDate date, boolean recordKnown, boolean hasRecord,
                         boolean aiWorkoutKnown, boolean hasPendingAiWorkout,
                         boolean sharedWorkoutKnown, boolean hasPendingSharedWorkout,
                         boolean missionKnown, boolean hasPendingMission) {
            this.date = Objects.requireNonNull(date);
            this.recordKnown = recordKnown; this.hasRecord = hasRecord;
            this.aiWorkoutKnown = aiWorkoutKnown; this.hasPendingAiWorkout = hasPendingAiWorkout;
            this.sharedWorkoutKnown = sharedWorkoutKnown; this.hasPendingSharedWorkout = hasPendingSharedWorkout;
            this.workoutKnown = aiWorkoutKnown || sharedWorkoutKnown;
            this.hasPendingWorkout = aiWorkoutKnown && hasPendingAiWorkout
                    || sharedWorkoutKnown && hasPendingSharedWorkout;
            this.missionKnown = missionKnown; this.hasPendingMission = hasPendingMission;
        }

        public static Snapshot empty(LocalDate date) {
            return new Snapshot(date, false, false, false, false, false, false, false, false);
        }

        public Snapshot withRecord(boolean present) {
            return new Snapshot(date, true, present, aiWorkoutKnown, hasPendingAiWorkout,
                    sharedWorkoutKnown, hasPendingSharedWorkout, missionKnown, hasPendingMission);
        }

        /** Legacy aggregate fixtures only; foreground updates must identify their actual source. */
        public Snapshot withWorkout(boolean pending) {
            return new Snapshot(date, recordKnown, hasRecord, true, pending, true, false,
                    missionKnown, hasPendingMission);
        }

        public Snapshot withAiWorkout(boolean pending) {
            return new Snapshot(date, recordKnown, hasRecord, true, pending,
                    sharedWorkoutKnown, hasPendingSharedWorkout, missionKnown, hasPendingMission);
        }

        public Snapshot withSharedWorkout(boolean pending) {
            return new Snapshot(date, recordKnown, hasRecord, aiWorkoutKnown, hasPendingAiWorkout,
                    true, pending, missionKnown, hasPendingMission);
        }

        public Snapshot withMission(boolean pending) {
            return new Snapshot(date, recordKnown, hasRecord, aiWorkoutKnown, hasPendingAiWorkout,
                    sharedWorkoutKnown, hasPendingSharedWorkout, true, pending);
        }
    }

    public static boolean eligible(Kind kind, Settings settings, Snapshot snapshot, LocalDate date) {
        if (kind == null || settings == null || date == null || !settings.enabled(kind)) return false;
        boolean current = snapshot != null && date.equals(snapshot.date);
        switch (kind) {
            // Unknown/offline state permits only a neutral "check your records" reminder.
            case RECORD: return !current || !snapshot.recordKnown || !snapshot.hasRecord;
            case WORKOUT: return current && snapshot.workoutKnown && snapshot.hasPendingWorkout;
            case MISSION: return current && snapshot.missionKnown && snapshot.hasPendingMission;
            default: return false;
        }
    }

    /** Future-only reservation. Yesterday's cached plans are never carried into a new day. */
    public static ZonedDateTime next(Kind kind, Settings settings, Snapshot snapshot, ZonedDateTime now) {
        Objects.requireNonNull(now);
        if (kind == null || settings == null || !settings.enabled(kind)) return null;
        ZonedDateTime local = now.withZoneSameInstant(ZONE);
        LocalDate day = local.toLocalDate();
        ZonedDateTime chosen = at(day, settings.minute(kind));
        if (kind == Kind.RECORD) {
            return chosen.isAfter(local) && eligible(kind, settings, snapshot, day)
                    ? chosen : at(day.plusDays(1), settings.minute(kind));
        }
        return chosen.isAfter(local) && eligible(kind, settings, snapshot, day) ? chosen : null;
    }

    /** Reject stale, early, completed, disabled and duplicate deliveries before posting anything. */
    public static boolean canDeliver(Kind kind, Settings settings, Snapshot snapshot,
                                     LocalDate expectedDate, ZonedDateTime now, LocalDate lastDelivered) {
        if (now == null || expectedDate == null || expectedDate.equals(lastDelivered)) return false;
        ZonedDateTime local = now.withZoneSameInstant(ZONE);
        return expectedDate.equals(local.toLocalDate())
                && eligible(kind, settings, snapshot, expectedDate)
                && !local.isBefore(at(expectedDate, settings.minute(kind)));
    }

    private static ZonedDateTime at(LocalDate date, int minute) {
        return date.atTime(LocalTime.of(minute / 60, minute % 60)).atZone(ZONE);
    }

    private static void checkMinute(int minute) {
        if (minute < 0 || minute >= 24 * 60) throw new IllegalArgumentException("Invalid reminder time");
    }
}
