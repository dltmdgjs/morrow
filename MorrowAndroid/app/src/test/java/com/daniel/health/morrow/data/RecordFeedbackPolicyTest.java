package com.daniel.health.morrow.data;

import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import java.math.BigDecimal;
import java.time.LocalDate;
import org.junit.Test;
import static org.junit.Assert.*;

/** Pure presentation policy: only a verified, current-day server receipt earns celebration. */
public final class RecordFeedbackPolicyTest {
    private static final LocalDate TODAY = LocalDate.of(2026, 10, 24);

    @Test public void firstEverTodayShowsTheFirstRecordTitle() {
        JsonObject feedback = feedback(TODAY, 1);
        feedback.addProperty("firstEver", true);
        RecordFeedbackPolicy.Presentation result = present("FOOD", "CREATED", TODAY, feedback);
        assertEquals("첫 기록을 남겼어요!", result.title);
        assertEquals("", result.subtitle);
        assertEquals("record-day:2026-10-24", result.dailyKey);
        assertTrue(result.celebrate);
        assertFalse(result.milestone);
    }

    @Test public void startingAgainShowsTodayFirstRecordWithoutInventingALifetimeFirst() {
        JsonObject feedback = feedback(TODAY, 1);
        feedback.addProperty("firstEver", false);
        RecordFeedbackPolicy.Presentation result = present("EXERCISE", "CREATED", TODAY, feedback);
        assertEquals("오늘 첫 기록을 남겼어요!", result.title);
        assertTrue(result.celebrate);
        assertFalse(result.milestone);
    }

    @Test public void dayNUsesTheServerStreakAndWorksAcrossAllThreeRecordTypes() {
        for (String type : new String[]{"FOOD", "EXERCISE", "WEIGHT"}) {
            RecordFeedbackPolicy.Presentation result = present(type, "CREATED", TODAY, feedback(TODAY, 4));
            assertEquals("4일 연속 기록했어요!", result.title);
            assertEquals("오늘의 첫 기록을 남겼어요", result.subtitle);
            assertTrue(result.celebrate);
            assertFalse(result.milestone);
        }
    }

    @Test public void onlySevenAndThirtyDaysUseTheStrongerMilestoneTreatment() {
        for (int day : new int[]{2, 6, 7, 8, 29, 30, 31, 365}) {
            RecordFeedbackPolicy.Presentation result = present("FOOD", "CREATED", TODAY, feedback(TODAY, day));
            assertTrue(result.celebrate);
            assertEquals(day == 7 || day == 30, result.milestone);
        }
    }

    @Test public void inconsistentFirstEverDoesNotReplaceTheVerifiedStreak() {
        JsonObject feedback = feedback(TODAY, 4);
        feedback.addProperty("firstEver", true);
        assertEquals("4일 연속 기록했어요!", present("FOOD", "CREATED", TODAY, feedback).title);
        feedback = feedback(TODAY, 1);
        feedback.addProperty("firstEver", "true");
        assertEquals("오늘 첫 기록을 남겼어요!", present("FOOD", "CREATED", TODAY, feedback).title);
    }

    @Test public void absentOrPartialFeedbackAndLegacyWeightUpsertStayPlain() {
        assertPlain(present("FOOD", "CREATED", TODAY, null), "기록을 저장했어요");
        assertPlain(present("EXERCISE", "CREATED", TODAY, new JsonObject()), "기록을 저장했어요");
        assertPlain(present("WEIGHT", "UPDATED", TODAY, null), "기록을 수정했어요");
        assertPlain(present("WEIGHT", "UPDATED", TODAY, feedback(TODAY, 7)), "기록을 수정했어요");
    }

    @Test public void updatedServerKindAlwaysAcknowledgesAnEditWithoutCelebrating() {
        JsonObject feedback = feedback(TODAY, 7);
        feedback.addProperty("kind", "UPDATED");
        assertPlain(present("WEIGHT", "CREATED", TODAY, feedback), "기록을 수정했어요");
    }

    @Test public void repeatedOrUnrecognizedServerKindIsOnlyASaveConfirmation() {
        for (String kind : new String[]{"SAVED", "DAILY", "FIRST_EVER", "", "first_daily"}) {
            JsonObject feedback = feedback(TODAY, 7);
            feedback.addProperty("kind", kind);
            assertPlain(present("FOOD", "CREATED", TODAY, feedback), "기록을 저장했어요");
        }
    }

    @Test public void mismatchedRecordDateCannotCelebrateOrTurnACreateIntoAnEdit() {
        JsonObject feedback = feedback(TODAY.minusDays(1), 7);
        assertPlain(present("FOOD", "CREATED", TODAY, feedback), "기록을 저장했어요");
        feedback.addProperty("kind", "UPDATED");
        assertPlain(present("FOOD", "CREATED", TODAY, feedback), "기록을 저장했어요");
    }

    @Test public void staleServerTodayCannotCelebrateAfterMidnight() {
        JsonObject feedback = feedback(TODAY, 7);
        feedback.addProperty("today", TODAY.minusDays(1).toString());
        assertPlain(present("FOOD", "CREATED", TODAY, feedback), "기록을 저장했어요");
        feedback.addProperty("today", TODAY.plusDays(1).toString());
        assertPlain(present("FOOD", "CREATED", TODAY, feedback), "기록을 저장했어요");
    }

    @Test public void dayKeyMustMatchTheExactServerDayRatherThanAnyNonemptyIdentifier() {
        for (String key : new String[]{"", "record-day:2026-10-23", "record-day:2026-10-24:FOOD", "1", "record-day:2026-10-24 "}) {
            JsonObject feedback = feedback(TODAY, 4);
            feedback.addProperty("eventKey", key);
            assertPlain(present("FOOD", "CREATED", TODAY, feedback), "기록을 저장했어요");
        }
    }

    @Test public void nonintegerMissingOrOutOfRangeStreakNeverEarnsFireworks() {
        for (String invalid : new String[]{"0", "-1", "1.5", "100001", "10000000000000000000000"}) {
            JsonObject feedback = feedback(TODAY, 4);
            feedback.addProperty("currentStreak", new BigDecimal(invalid));
            assertPlain(present("FOOD", "CREATED", TODAY, feedback), "기록을 저장했어요");
        }
        JsonObject feedback = feedback(TODAY, 4);
        feedback.remove("currentStreak");
        assertPlain(present("FOOD", "CREATED", TODAY, feedback), "기록을 저장했어요");
        feedback.addProperty("currentStreak", "7");
        assertPlain(present("FOOD", "CREATED", TODAY, feedback), "기록을 저장했어요");
        feedback.addProperty("currentStreak", true);
        assertPlain(present("FOOD", "CREATED", TODAY, feedback), "기록을 저장했어요");
    }

    @Test public void malformedDatesNullsAndObjectFieldsDegradeToPlainSave() {
        for (String field : new String[]{"kind", "recordDate", "today", "eventKey"}) {
            JsonObject feedback = feedback(TODAY, 4);
            feedback.add(field, JsonNull.INSTANCE);
            assertPlain(present("FOOD", "CREATED", TODAY, feedback), "기록을 저장했어요");
            feedback.add(field, new JsonObject());
            assertPlain(present("FOOD", "CREATED", TODAY, feedback), "기록을 저장했어요");
            feedback.add(field, new JsonArray());
            assertPlain(present("FOOD", "CREATED", TODAY, feedback), "기록을 저장했어요");
        }
        JsonObject feedback = feedback(TODAY, 4);
        feedback.addProperty("recordDate", "2026-02-30");
        assertPlain(present("FOOD", "CREATED", TODAY, feedback), "기록을 저장했어요");
        feedback = feedback(TODAY, 4);
        feedback.addProperty("today", "not-a-date");
        assertPlain(present("FOOD", "CREATED", TODAY, feedback), "기록을 저장했어요");
    }

    @Test public void backdatedAndFutureDatedRecordsNeverCelebrateEvenWithFirstDailyFeedback() {
        for (LocalDate date : new LocalDate[]{TODAY.minusDays(1), TODAY.plusDays(1)}) {
            RecordFeedbackPolicy.Presentation result = present("FOOD", "CREATED", date, feedback(date, 7));
            assertPlain(result, date.equals(TODAY.minusDays(1)) ? "10월 23일 기록을 저장했어요" : "10월 25일 기록을 저장했어요");
        }
        assertPlain(present("WEIGHT", "UPDATED", TODAY.minusDays(1), feedback(TODAY.minusDays(1), 7)),
                "10월 23일 기록을 수정했어요");
    }

    @Test public void suppressingAnAlreadyConsumedCelebrationKeepsAPlainConfirmation() {
        RecordSaveEvent event = RecordSaveEvent.confirmed("FOOD", "CREATED", TODAY, feedback(TODAY, 7));
        RecordFeedbackPolicy.Presentation result = RecordFeedbackPolicy.present(event, TODAY);
        assertTrue(result.celebrate);
        assertPlain(result.withoutCelebration(event, TODAY), "기록을 저장했어요");
    }

    @Test public void noReceiptOrNoCurrentDayDoesNotInventAnAcknowledgment() {
        assertNull(RecordFeedbackPolicy.present(null, TODAY));
        assertNull(RecordFeedbackPolicy.present(RecordSaveEvent.confirmed("FOOD", "CREATED", TODAY, null), null));
    }

    private static RecordFeedbackPolicy.Presentation present(String type, String operation,
                                                              LocalDate date, JsonObject feedback) {
        return RecordFeedbackPolicy.present(RecordSaveEvent.confirmed(type, operation, date, feedback), TODAY);
    }

    private static JsonObject feedback(LocalDate date, int streak) {
        JsonObject value = new JsonObject();
        value.addProperty("kind", "FIRST_DAILY");
        value.addProperty("recordDate", date.toString());
        value.addProperty("today", TODAY.toString());
        value.addProperty("eventKey", "record-day:" + date);
        value.addProperty("currentStreak", streak);
        value.addProperty("firstEver", false);
        return value;
    }

    private static void assertPlain(RecordFeedbackPolicy.Presentation result, String title) {
        assertNotNull(result);
        assertEquals(title, result.title);
        assertEquals("", result.subtitle);
        assertEquals("", result.dailyKey);
        assertFalse(result.celebrate);
        assertFalse(result.milestone);
    }
}
