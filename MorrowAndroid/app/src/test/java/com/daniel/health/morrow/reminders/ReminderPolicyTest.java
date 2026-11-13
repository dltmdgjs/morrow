package com.daniel.health.morrow.reminders;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import org.junit.Test;
import static com.daniel.health.morrow.reminders.ReminderPolicy.*;
import static org.junit.Assert.*;

public final class ReminderPolicyTest {
    private final LocalDate day = LocalDate.of(2026, 11, 14);

    @Test public void defaultsRequireSeparateOptInForEveryCategory() {
        Settings settings = Settings.defaults();
        assertFalse(settings.recordEnabled); assertFalse(settings.workoutEnabled); assertFalse(settings.missionEnabled);
        assertEquals(1260, settings.recordMinute); assertEquals(1140, settings.workoutMinute); assertEquals(1200, settings.missionMinute);
        for (Kind kind : Kind.values()) {
            assertNull(next(kind, settings, pending(), at(10, 0)));
            assertFalse(canDeliver(kind, settings, pending(), day, at(23, 0), null));
        }
    }

    @Test public void changingOneSettingPreservesOtherCategoriesAndTheOriginal() {
        Settings original = Settings.defaults();
        Settings changed = original.withEnabled(Kind.RECORD, true).withMinute(Kind.RECORD, 525);
        assertEquals(Settings.defaults(), original);
        assertEquals(new Settings(true, 525, false, 1140, false, 1200), changed);
        assertEquals(changed.hashCode(), new Settings(true, 525, false, 1140, false, 1200).hashCode());
        assertFalse(changed.workoutEnabled); assertFalse(changed.missionEnabled);
    }

    @Test public void allMinuteBoundariesAreValidatedEvenWhenDisabled() {
        int[] bad = {-1, 1440, Integer.MIN_VALUE, Integer.MAX_VALUE};
        for (int minute : bad) {
            illegal(() -> new Settings(false, minute, false, 0, false, 0));
            illegal(() -> new Settings(false, 0, false, minute, false, 0));
            illegal(() -> new Settings(false, 0, false, 0, false, minute));
            for (Kind kind : Kind.values()) illegal(() -> Settings.defaults().withMinute(kind, minute));
        }
        assertEquals(0, Settings.defaults().withMinute(Kind.RECORD, 0).minute(Kind.RECORD));
        assertEquals(1439, Settings.defaults().withMinute(Kind.RECORD, 1439).minute(Kind.RECORD));
    }

    @Test public void unknownRecordsAllowNeutralReminderButUnknownPlansAndMissionsDoNot() {
        Settings settings = enabled(); Snapshot unknown = Snapshot.empty(day);
        assertTrue(eligible(Kind.RECORD, settings, unknown, day));
        assertFalse(eligible(Kind.WORKOUT, settings, unknown, day));
        assertFalse(eligible(Kind.MISSION, settings, unknown, day));
        assertTrue(eligible(Kind.RECORD, settings, null, day));
        assertFalse(eligible(Kind.WORKOUT, settings, null, day));
        assertFalse(eligible(Kind.MISSION, settings, null, day));
    }

    @Test public void snapshotUpdatesAreImmutableAndPreserveTheOtherConfirmedFlags() {
        Snapshot empty = Snapshot.empty(day);
        Snapshot record = empty.withRecord(true);
        Snapshot workout = record.withWorkout(true);
        Snapshot all = workout.withMission(true);
        assertFalse(empty.recordKnown); assertFalse(empty.workoutKnown); assertFalse(empty.missionKnown);
        assertTrue(all.recordKnown); assertTrue(all.hasRecord);
        assertTrue(all.workoutKnown); assertTrue(all.hasPendingWorkout);
        assertTrue(all.missionKnown); assertTrue(all.hasPendingMission);
        assertFalse(workout.missionKnown); assertFalse(record.workoutKnown);
        Snapshot completed = all.withWorkout(false).withMission(false).withRecord(false);
        assertTrue(completed.recordKnown); assertFalse(completed.hasRecord);
        assertTrue(completed.workoutKnown); assertFalse(completed.hasPendingWorkout);
        assertTrue(completed.missionKnown); assertFalse(completed.hasPendingMission);
        assertTrue(all.hasRecord); assertTrue(all.hasPendingWorkout); assertTrue(all.hasPendingMission);
    }

    @Test public void confirmedCompletionSuppressesOnlyTheRelevantReminder() {
        Snapshot snapshot = pending().withRecord(true).withWorkout(false);
        assertFalse(eligible(Kind.RECORD, enabled(), snapshot, day));
        assertFalse(eligible(Kind.WORKOUT, enabled(), snapshot, day));
        assertTrue(eligible(Kind.MISSION, enabled(), snapshot, day));
        assertFalse(eligible(Kind.MISSION, enabled(), snapshot.withMission(false), day));
    }

    @Test public void oldOrFutureSnapshotsDoNotDescribeTodaysPlans() {
        for (LocalDate other : new LocalDate[]{day.minusDays(1), day.plusDays(1)}) {
            Snapshot snapshot = Snapshot.empty(other).withRecord(true).withWorkout(true).withMission(true);
            assertTrue(eligible(Kind.RECORD, enabled(), snapshot, day));
            assertFalse(eligible(Kind.WORKOUT, enabled(), snapshot, day));
            assertFalse(eligible(Kind.MISSION, enabled(), snapshot, day));
        }
    }

    @Test public void reservationsUseSelectedHoursAndAreStrictlyInTheFuture() {
        Settings settings = enabled();
        assertEquals(at(21, 0), next(Kind.RECORD, settings, pending(), at(10, 0)));
        assertEquals(at(19, 0), next(Kind.WORKOUT, settings, pending(), at(10, 0)));
        assertEquals(at(20, 0), next(Kind.MISSION, settings, pending(), at(10, 0)));
        assertEquals(at(21, 0).plusDays(1), next(Kind.RECORD, settings, pending(), at(21, 0)));
        assertNull(next(Kind.WORKOUT, settings, pending(), at(19, 0)));
        assertNull(next(Kind.MISSION, settings, pending(), at(20, 0)));
        assertNull(next(Kind.WORKOUT, settings, pending(), at(22, 0)));
        assertNull(next(Kind.MISSION, settings, pending(), at(22, 0)));
    }

    @Test public void recordedTodayStillAllowsARegularReminderTomorrow() {
        assertEquals(at(21, 0).plusDays(1), next(Kind.RECORD, enabled(), pending().withRecord(true), at(10, 0)));
        assertEquals(at(21, 0).plusDays(1), next(Kind.RECORD, enabled(), pending(), at(23, 59)));
    }

    @Test public void pendingStatusIsRequiredBeforeReservingWorkoutOrMission() {
        assertNull(next(Kind.WORKOUT, enabled(), Snapshot.empty(day), at(10, 0)));
        assertNull(next(Kind.MISSION, enabled(), Snapshot.empty(day), at(10, 0)));
        assertNull(next(Kind.WORKOUT, enabled(), pending().withWorkout(false), at(10, 0)));
        assertNull(next(Kind.MISSION, enabled(), pending().withMission(false), at(10, 0)));
    }

    @Test public void deliveryRejectsDisabledCompletedEarlyAndDuplicateAlarms() {
        Settings settings = enabled(); Snapshot snapshot = pending();
        assertTrue(canDeliver(Kind.RECORD, settings, snapshot, day, at(21, 0), null));
        assertFalse(canDeliver(Kind.RECORD, settings, snapshot, day, at(20, 59), null));
        assertFalse(canDeliver(Kind.RECORD, settings, snapshot, day, at(21, 0), day));
        assertTrue(canDeliver(Kind.RECORD, settings, snapshot, day, at(21, 0), day.minusDays(1)));
        assertFalse(canDeliver(Kind.RECORD, settings, snapshot.withRecord(true), day, at(21, 0), null));
        for (Kind kind : Kind.values()) {
            assertFalse(canDeliver(kind, settings.withEnabled(kind, false), snapshot, day, at(23, 0), null));
        }
        assertFalse(canDeliver(Kind.WORKOUT, settings, snapshot.withWorkout(false), day, at(23, 0), null));
        assertFalse(canDeliver(Kind.MISSION, settings, snapshot.withMission(false), day, at(23, 0), null));
    }

    @Test public void sameDayDozeDelayIsAllowedButPreviousDayDeliveryIsDropped() {
        assertTrue(canDeliver(Kind.RECORD, enabled(), pending(), day, at(23, 59), null));
        assertTrue(canDeliver(Kind.WORKOUT, enabled(), pending(), day, at(23, 59), null));
        assertTrue(canDeliver(Kind.MISSION, enabled(), pending(), day, at(23, 59), null));
        for (Kind kind : Kind.values()) {
            assertFalse(canDeliver(kind, enabled(), pending(), day, at(0, 0).plusDays(1), null));
            assertFalse(canDeliver(kind, enabled(), pending(), day.plusDays(1), at(23, 59), null));
        }
    }

    @Test public void deviceTimezoneDoesNotChangeTheServersSeoulDayOrReminderHour() {
        ZonedDateTime inLosAngeles = at(18, 0).withZoneSameInstant(ZoneId.of("America/Los_Angeles"));
        assertEquals(at(21, 0), next(Kind.RECORD, enabled(), pending(), inLosAngeles));
        assertTrue(canDeliver(Kind.RECORD, enabled(), pending(), day,
                at(21, 0).withZoneSameInstant(ZoneId.of("UTC")), null));
        ZonedDateTime nextSeoulDay = at(0, 0).plusDays(1).withZoneSameInstant(ZoneId.of("America/New_York"));
        assertFalse(canDeliver(Kind.MISSION, enabled(), pending(), day, nextSeoulDay, null));
        assertEquals(at(21, 0).plusDays(1), next(Kind.RECORD, enabled(), pending(), nextSeoulDay));
    }

    @Test public void leapYearAndYearEndReservationsUseCalendarDays() {
        Settings settings = enabled();
        ZonedDateTime leapEve = ZonedDateTime.of(2028, 2, 28, 22, 0, 0, 0, ZONE);
        assertEquals(LocalDate.of(2028, 2, 29), next(Kind.RECORD, settings, null, leapEve).toLocalDate());
        ZonedDateTime yearEnd = ZonedDateTime.of(2026, 12, 31, 22, 0, 0, 0, ZONE);
        assertEquals(LocalDate.of(2027, 1, 1), next(Kind.RECORD, settings, null, yearEnd).toLocalDate());
    }

    @Test public void independentAccountsCannotShareSettingsOrSnapshotState() {
        Settings first = enabled(); Settings second = Settings.defaults();
        Snapshot firstSnapshot = pending().withRecord(true);
        Snapshot secondSnapshot = Snapshot.empty(day);
        assertFalse(eligible(Kind.RECORD, first, firstSnapshot, day));
        assertFalse(eligible(Kind.RECORD, second, secondSnapshot, day));
        assertTrue(eligible(Kind.RECORD, second.withEnabled(Kind.RECORD, true), secondSnapshot, day));
        assertFalse(eligible(Kind.WORKOUT, second.withEnabled(Kind.WORKOUT, true), secondSnapshot, day));
        assertEquals(Settings.defaults(), second); assertFalse(secondSnapshot.recordKnown);
    }

    @Test public void invalidDeliveryInputsFailClosed() {
        assertFalse(eligible(null, enabled(), pending(), day));
        assertFalse(eligible(Kind.RECORD, null, pending(), day));
        assertFalse(eligible(Kind.RECORD, enabled(), pending(), null));
        assertFalse(canDeliver(Kind.RECORD, enabled(), pending(), null, at(23, 0), null));
        assertFalse(canDeliver(Kind.RECORD, enabled(), pending(), day, null, null));
        assertFalse(canDeliver(null, enabled(), pending(), day, at(23, 0), null));
        assertFalse(canDeliver(Kind.RECORD, null, pending(), day, at(23, 0), null));
    }

    @Test public void completingTheOnlyKnownAiPlanClearsItsReminderWithoutInventingSharedState() {
        Snapshot snapshot = Snapshot.empty(day).withAiWorkout(true);
        assertTrue(snapshot.aiWorkoutKnown); assertTrue(snapshot.hasPendingAiWorkout);
        assertFalse(snapshot.sharedWorkoutKnown); assertFalse(snapshot.hasPendingSharedWorkout);
        assertTrue(eligible(Kind.WORKOUT, enabled(), snapshot, day));
        Snapshot completed = snapshot.withAiWorkout(false);
        assertTrue(completed.workoutKnown); assertFalse(completed.hasPendingWorkout);
        assertFalse(completed.sharedWorkoutKnown);
        assertFalse(eligible(Kind.WORKOUT, enabled(), completed, day));
    }

    @Test public void completingAiPlansDoesNotEraseAConfirmedPendingSharedPlan() {
        Snapshot snapshot = Snapshot.empty(day).withAiWorkout(true).withSharedWorkout(true);
        Snapshot aiCompleted = snapshot.withAiWorkout(false);
        assertTrue(aiCompleted.hasPendingWorkout); assertFalse(aiCompleted.hasPendingAiWorkout);
        assertTrue(aiCompleted.sharedWorkoutKnown); assertTrue(aiCompleted.hasPendingSharedWorkout);
        assertTrue(eligible(Kind.WORKOUT, enabled(), aiCompleted, day));
        Snapshot bothCompleted = aiCompleted.withSharedWorkout(false);
        assertFalse(bothCompleted.hasPendingWorkout);
        assertFalse(eligible(Kind.WORKOUT, enabled(), bothCompleted, day));
    }

    @Test public void completingSharedPlansDoesNotErasePendingAiPlans() {
        Snapshot snapshot = Snapshot.empty(day).withSharedWorkout(true).withAiWorkout(true);
        Snapshot sharedCompleted = snapshot.withSharedWorkout(false);
        assertTrue(sharedCompleted.hasPendingWorkout); assertFalse(sharedCompleted.hasPendingSharedWorkout);
        assertTrue(sharedCompleted.aiWorkoutKnown); assertTrue(sharedCompleted.hasPendingAiWorkout);
        assertTrue(eligible(Kind.WORKOUT, enabled(), sharedCompleted, day));
        assertFalse(sharedCompleted.withAiWorkout(false).hasPendingWorkout);
    }

    @Test public void completingTheOnlyKnownSharedPlanDoesNotInventAiState() {
        Snapshot snapshot = Snapshot.empty(day).withSharedWorkout(true).withSharedWorkout(false);
        assertTrue(snapshot.workoutKnown); assertFalse(snapshot.hasPendingWorkout);
        assertFalse(snapshot.aiWorkoutKnown); assertFalse(snapshot.hasPendingAiWorkout);
        assertTrue(snapshot.sharedWorkoutKnown); assertFalse(snapshot.hasPendingSharedWorkout);
        assertFalse(eligible(Kind.WORKOUT, enabled(), snapshot, day));
    }

    @Test public void sourceFlagsSurviveRecordAndMissionUpdatesButNeverApplyToAnotherDay() {
        Snapshot original = Snapshot.empty(day).withAiWorkout(true).withSharedWorkout(false);
        Snapshot snapshot = original.withRecord(true).withMission(true);
        assertTrue(snapshot.hasPendingAiWorkout); assertTrue(snapshot.sharedWorkoutKnown);
        assertFalse(snapshot.hasPendingSharedWorkout);
        assertFalse(eligible(Kind.WORKOUT, enabled(), snapshot, day.plusDays(1)));
        assertFalse(eligible(Kind.WORKOUT, enabled(), snapshot, day.minusDays(1)));
        assertTrue(original.hasPendingWorkout); assertFalse(original.recordKnown); assertFalse(original.missionKnown);
    }

    private Snapshot pending() { return Snapshot.empty(day).withRecord(false).withWorkout(true).withMission(true); }
    private Settings enabled() { return Settings.defaults().withEnabled(Kind.RECORD, true)
            .withEnabled(Kind.WORKOUT, true).withEnabled(Kind.MISSION, true); }
    private ZonedDateTime at(int hour, int minute) { return day.atTime(hour, minute).atZone(ZONE); }
    private static void illegal(Runnable action) {
        try { action.run(); fail("Invalid time must not be accepted"); }
        catch (IllegalArgumentException expected) { }
    }
}
