package com.daniel.health.morrow.remote;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.Test;
import static org.junit.Assert.*;

/** Pure fixtures: no Android runtime, server, account, timer thread, or saved records. */
public final class ExerciseCaloriePreviewTest {
    private static final long MASTER = 17;
    private static final LocalDate DAY = LocalDate.now().minusDays(1);

    @Test public void validInputAutomaticallyRequestsOnlyAfter250Millis() {
        Fixture fixture = new Fixture();
        fixture.update("20");
        fixture.assertEmpty(ExerciseCaloriePreview.Status.LOADING);
        assertEquals(250, ExerciseCaloriePreview.INPUT_DELAY_MS);
        assertEquals(250, fixture.scheduler.jobs.get(0).delay);
        fixture.scheduler.advance(249);
        assertEquals(0, fixture.estimator.requests.size());
        fixture.scheduler.advance(1);
        assertEquals(1, fixture.estimator.requests.size());
        JsonObject body = fixture.request(0).body;
        assertEquals(3, body.size());
        assertEquals(DAY.toString(), body.get("date").getAsString());
        assertEquals(MASTER, body.get("exerciseMasterId").getAsLong());
        assertEquals(20, body.get("durationMinutes").getAsInt());
        assertFalse(body.has("caloriesBurned"));
        assertFalse(body.has("estimatedCalories"));
    }

    @Test public void responseDisplaysServerCaloriesAndItsExactHistoricalWeight() {
        Fixture fixture = requested("20");
        fixture.request(0).success(response(MASTER, 20, "156", "77.50"));
        assertEquals(ExerciseCaloriePreview.Status.READY, fixture.last().status);
        assertEquals(Integer.valueOf(156), fixture.last().calories);
        assertEquals(new BigDecimal("77.50"), fixture.last().bodyWeight);
        assertFalse(fixture.last().unauthorized);
        assertFalse(fixture.last().weightRequired);
        assertNull(fixture.last().bodyWeightRecordedDate);
        assertNull(fixture.last().bodyWeightSource);
        assertEquals("계산에 사용한 체중 77.5 kg · 실제 소모량과 다를 수 있어요.", fixture.last().description());
    }

    @Test public void sameDayWeightMetadataShowsActualDateAndWeightWithoutFallbackWarning() {
        Fixture fixture = requested("20");
        fixture.request(0).success(responseWithBasis(DAY, "SAME_DAY"));
        assertEquals(ExerciseCaloriePreview.Status.READY, fixture.last().status);
        assertEquals(DAY, fixture.last().bodyWeightRecordedDate);
        assertEquals(ExerciseCaloriePreview.WeightSource.SAME_DAY, fixture.last().bodyWeightSource);
        assertEquals(displayDate(DAY) + " 체중 77.5 kg 기준 · 실제 소모량과 다를 수 있어요.", fixture.last().description());
        assertFalse(fixture.last().weightRequired);
    }

    @Test public void previousWeightMetadataShowsItsActualHistoricalDateRatherThanExerciseDate() {
        LocalDate recordedDate = DAY.minusDays(30);
        Fixture fixture = requested("20");
        fixture.request(0).success(responseWithBasis(recordedDate, "PREVIOUS_RECORD"));
        assertEquals(ExerciseCaloriePreview.Status.READY, fixture.last().status);
        assertEquals(recordedDate, fixture.last().bodyWeightRecordedDate);
        assertEquals(ExerciseCaloriePreview.WeightSource.PREVIOUS_RECORD, fixture.last().bodyWeightSource);
        assertEquals(displayDate(recordedDate) + " 체중 77.5 kg 기준 · 실제 소모량과 다를 수 있어요.", fixture.last().description());
        assertFalse(fixture.last().weightRequired);
    }

    @Test public void nextWeightMetadataShowsActualDateAndWhyLaterWeightWasUsed() {
        LocalDate recordedDate = LocalDate.now();
        Fixture fixture = requested("20");
        fixture.request(0).success(responseWithBasis(recordedDate, "NEXT_RECORD"));
        assertEquals(ExerciseCaloriePreview.Status.READY, fixture.last().status);
        assertEquals(recordedDate, fixture.last().bodyWeightRecordedDate);
        assertEquals(ExerciseCaloriePreview.WeightSource.NEXT_RECORD, fixture.last().bodyWeightSource);
        assertEquals(displayDate(recordedDate) + " 체중 77.5 kg 기준\n이전 기록이 없어 가장 가까운 이후 체중으로 계산했어요.", fixture.last().description());
        assertFalse(fixture.last().weightRequired);
    }

    @Test public void normalZeroCaloriesAreReadyNotUnknownOrAnError() {
        Fixture fixture = requested("1");
        fixture.request(0).success(response(MASTER, 1, "0", "40"));
        assertEquals(ExerciseCaloriePreview.Status.READY, fixture.last().status);
        assertEquals(Integer.valueOf(0), fixture.last().calories);
        assertEquals(new BigDecimal("40"), fixture.last().bodyWeight);
    }

    @Test public void rapidTypingCoalescesToOneLatestRequest() {
        Fixture fixture = new Fixture();
        fixture.update("2");
        fixture.scheduler.advance(100);
        fixture.update("20");
        fixture.scheduler.advance(100);
        fixture.update("200");
        assertTrue(fixture.scheduler.jobs.get(0).cancelled);
        assertTrue(fixture.scheduler.jobs.get(1).cancelled);
        fixture.scheduler.advance(249);
        assertEquals(0, fixture.estimator.requests.size());
        fixture.scheduler.advance(1);
        assertEquals(1, fixture.estimator.requests.size());
        assertEquals(200, fixture.request(0).body.get("durationMinutes").getAsInt());
    }

    @Test public void equalParsedInputDoesNotReschedulePendingOrRepeatACompletedRequest() {
        Fixture fixture = new Fixture();
        fixture.update("20");
        fixture.scheduler.advance(100);
        fixture.update(" 20 ");
        fixture.update("020");
        assertEquals(1, fixture.scheduler.jobs.size());
        fixture.scheduler.advance(150);
        assertEquals(1, fixture.estimator.requests.size());
        fixture.update("20");
        assertEquals(1, fixture.scheduler.jobs.size());
        fixture.request(0).success(response(MASTER, 20, "80", "70"));
        int changes = fixture.snapshots.size();
        fixture.update("20");
        fixture.scheduler.advance(250);
        assertEquals(1, fixture.estimator.requests.size());
        assertEquals(changes, fixture.snapshots.size());
    }

    @Test public void changedInputCancelsInFlightRequestAndIgnoresItsLateSuccessAndError() {
        Fixture fixture = requested("20");
        PendingRequest first = fixture.request(0);
        fixture.update("30");
        assertTrue(first.cancelled);
        fixture.assertEmpty(ExerciseCaloriePreview.Status.LOADING);
        int changes = fixture.snapshots.size();
        first.success(response(MASTER, 20, "80", "70"));
        first.error(new ApiError(500, "OLD_ERROR", "이전 요청 오류"));
        assertEquals(changes, fixture.snapshots.size());
        fixture.scheduler.advance(250);
        fixture.request(1).success(response(MASTER, 30, "120", "70"));
        assertEquals(Integer.valueOf(120), fixture.last().calories);
    }

    @Test public void staleCancelledScheduledActionCannotLaunchAnOldRequest() {
        Fixture fixture = new Fixture();
        fixture.update("20");
        ScheduledJob previous = fixture.scheduler.jobs.get(0);
        fixture.update("30");
        previous.action.run(); // Simulate a posted action racing with cancellation.
        assertEquals(0, fixture.estimator.requests.size());
        fixture.scheduler.advance(250);
        assertEquals(1, fixture.estimator.requests.size());
        assertEquals(30, fixture.request(0).body.get("durationMinutes").getAsInt());
    }

    @Test public void clearingMinutesCancelsPendingWorkAndShowsPromptWithoutZero() {
        for (String input : new String[]{null, "", "   "}) {
            Fixture fixture = new Fixture();
            fixture.update("20");
            fixture.update(input);
            fixture.assertEmpty(ExerciseCaloriePreview.Status.PROMPT);
            assertFalse(fixture.last().unauthorized);
            assertTrue(fixture.scheduler.jobs.get(0).cancelled);
            fixture.scheduler.advance(250);
            assertEquals(0, fixture.estimator.requests.size());
        }
    }

    @Test public void invalidMinutesCancelOldResultsAndNeverRequest() {
        for (String input : new String[]{"0", "-1", "20.5", ".", "1441", "NaN", "2147483648"}) {
            Fixture fixture = requested("20");
            PendingRequest previous = fixture.request(0);
            fixture.update(input);
            fixture.assertEmpty(ExerciseCaloriePreview.Status.INVALID);
            assertTrue(previous.cancelled);
            int changes = fixture.snapshots.size();
            previous.success(response(MASTER, 20, "80", "70"));
            assertEquals(changes, fixture.snapshots.size());
            fixture.scheduler.advance(250);
            assertEquals(1, fixture.estimator.requests.size());
        }
    }

    @Test public void validDurationBoundsAreBothRequested() {
        for (String input : new String[]{"1", "1440"}) {
            Fixture fixture = requested(input);
            assertEquals(Integer.parseInt(input), fixture.request(0).body.get("durationMinutes").getAsInt());
        }
    }

    @Test public void missingOrInvalidMasterShowsSelectionPromptWithoutRequest() {
        for (Long master : new Long[]{null, 0L, -1L}) {
            Fixture fixture = requested("20");
            fixture.preview.update(false, master, DAY, "20");
            fixture.assertEmpty(ExerciseCaloriePreview.Status.PROMPT);
            assertTrue(fixture.request(0).cancelled);
            fixture.scheduler.advance(250);
            assertEquals(1, fixture.estimator.requests.size());
        }
    }

    @Test public void manualInputModeCancelsRequestAndNeverUsesEnteredManualCalories() {
        Fixture fixture = requested("20");
        fixture.preview.update(true, MASTER, DAY, "20");
        fixture.assertEmpty(ExerciseCaloriePreview.Status.PROMPT);
        assertTrue(fixture.request(0).cancelled);
        fixture.scheduler.advance(250);
        assertEquals(1, fixture.estimator.requests.size());
    }

    @Test public void clearingAnExistingResultDoesNotLeaveItsOldCaloriesVisible() {
        Fixture fixture = requested("20");
        fixture.request(0).success(response(MASTER, 20, "80", "70"));
        assertEquals(Integer.valueOf(80), fixture.last().calories);
        fixture.update("");
        fixture.assertEmpty(ExerciseCaloriePreview.Status.PROMPT);
    }

    @Test public void returningFromManualModeToTheSameInputsRequestsAgain() {
        Fixture fixture = requested("20");
        fixture.preview.update(true, MASTER, DAY, "20");
        fixture.update("20");
        fixture.scheduler.advance(250);
        assertEquals(2, fixture.estimator.requests.size());
        fixture.request(1).success(response(MASTER, 20, "80", "70"));
        assertEquals(ExerciseCaloriePreview.Status.READY, fixture.last().status);
    }

    @Test public void dateChangeCancelsPreviousRequestAndUsesTheNewHistoricalDate() {
        Fixture fixture = requested("20");
        LocalDate earlier = DAY.minusDays(10);
        fixture.preview.update(false, MASTER, earlier, "20");
        assertTrue(fixture.request(0).cancelled);
        fixture.assertEmpty(ExerciseCaloriePreview.Status.LOADING);
        fixture.scheduler.advance(250);
        assertEquals(earlier.toString(), fixture.request(1).body.get("date").getAsString());
        int changes = fixture.snapshots.size();
        fixture.request(0).success(response(MASTER, 20, "80", "70"));
        assertEquals(changes, fixture.snapshots.size());
        fixture.request(1).success(response(MASTER, 20, "72", "63"));
        assertEquals(new BigDecimal("63"), fixture.last().bodyWeight);
    }

    @Test public void nullOrFutureDateIsInvalidAndDoesNotRequest() {
        for (LocalDate date : new LocalDate[]{null, LocalDate.now().plusDays(1)}) {
            Fixture fixture = new Fixture();
            fixture.preview.update(false, MASTER, date, "20");
            fixture.assertEmpty(ExerciseCaloriePreview.Status.INVALID);
            assertEquals(0, fixture.scheduler.jobs.size());
            assertEquals(0, fixture.estimator.requests.size());
        }
    }

    @Test public void choosingAnotherExerciseCancelsOldEstimateEvenWithSameDuration() {
        Fixture fixture = requested("20");
        fixture.preview.update(false, 18L, DAY, "20");
        assertTrue(fixture.request(0).cancelled);
        fixture.scheduler.advance(250);
        assertEquals(18L, fixture.request(1).body.get("exerciseMasterId").getAsLong());
        fixture.request(1).success(response(18L, 20, "160", "70"));
        assertEquals(Integer.valueOf(160), fixture.last().calories);
    }

    @Test public void stopCancelsPendingDelayAndRejectsItsRacingAction() {
        Fixture fixture = new Fixture();
        fixture.update("20");
        ScheduledJob pending = fixture.scheduler.jobs.get(0);
        int changes = fixture.snapshots.size();
        fixture.preview.stop();
        assertTrue(pending.cancelled);
        fixture.scheduler.advance(250);
        pending.action.run();
        assertEquals(0, fixture.estimator.requests.size());
        assertEquals(changes, fixture.snapshots.size());
    }

    @Test public void stopCancelsInFlightWorkAndRejectsBothLateCallbacks() {
        Fixture fixture = requested("20");
        PendingRequest request = fixture.request(0);
        int changes = fixture.snapshots.size();
        fixture.preview.stop();
        assertTrue(request.cancelled);
        request.success(response(MASTER, 20, "80", "70"));
        request.error(new ApiError(500, "OLD_ERROR", "이전 오류"));
        assertEquals(changes, fixture.snapshots.size());
    }

    @Test public void resumingSameInputsAfterStopCanStartAFreshRequest() {
        Fixture fixture = requested("20");
        fixture.preview.stop();
        fixture.update("20");
        fixture.scheduler.advance(250);
        assertEquals(2, fixture.estimator.requests.size());
    }

    @Test public void missingWeightErrorIsShownWithoutFabricatingCaloriesOrSaveWarning() {
        Fixture fixture = requested("20");
        String message = "운동일 이전의 체중 기록이 없어 예상 소모 칼로리를 계산할 수 없습니다. 먼저 체중을 기록해 주세요.";
        fixture.request(0).error(new ApiError(422, "HTTP_ERROR", message));
        fixture.assertEmpty(ExerciseCaloriePreview.Status.ERROR);
        assertEquals(message, fixture.last().message);
        assertFalse(fixture.last().unauthorized);
        assertFalse(fixture.last().weightRequired);
        assertFalse(fixture.last().message.contains("저장 여부"));
    }

    @Test public void explicitWeightRequiredErrorEnablesRecoveryWithoutFabricatingCalories() {
        Fixture fixture = requested("20");
        String message = "체중 기록이 없어 소모 칼로리를 계산할 수 없습니다. 먼저 체중을 기록해 주세요.";
        fixture.request(0).error(new ApiError(422, ApiError.EXERCISE_WEIGHT_REQUIRED, message));
        fixture.assertEmpty(ExerciseCaloriePreview.Status.ERROR);
        assertTrue(fixture.last().weightRequired);
        assertFalse(fixture.last().unauthorized);
        assertEquals(message, fixture.last().description());
    }

    @Test public void unrelatedErrorsNeverEnableWeightRecoveryEvenWithSimilarMessageOrCode() {
        String message = "먼저 체중을 기록해 주세요.";
        for (ApiError error : new ApiError[]{
                new ApiError(404, ApiError.EXERCISE_WEIGHT_REQUIRED, message),
                new ApiError(500, ApiError.EXERCISE_WEIGHT_REQUIRED, message),
                new ApiError(422, "HTTP_ERROR", message),
                new ApiError(422, "OTHER_VALIDATION_ERROR", message),
                new ApiError(422, "exercise_weight_required", message),
                ApiError.network(false), ApiError.network(true)}) {
            Fixture fixture = requested("20");
            fixture.request(0).error(error);
            fixture.assertEmpty(ExerciseCaloriePreview.Status.ERROR);
            assertFalse(fixture.last().weightRequired);
            assertFalse(fixture.last().unauthorized);
        }
    }

    @Test public void weightRecoveryFlagClearsWhenInputIsClearedOrFreshEstimateSucceeds() {
        Fixture fixture = requested("20");
        fixture.request(0).error(new ApiError(422, ApiError.EXERCISE_WEIGHT_REQUIRED, "체중을 기록해주세요."));
        assertTrue(fixture.last().weightRequired);
        fixture.update("");
        fixture.assertEmpty(ExerciseCaloriePreview.Status.PROMPT);
        assertFalse(fixture.last().weightRequired);
        fixture.update("30");
        fixture.assertEmpty(ExerciseCaloriePreview.Status.LOADING);
        assertFalse(fixture.last().weightRequired);
        fixture.scheduler.advance(250);
        JsonObject response = response(MASTER, 30, "120", "77.5");
        response.addProperty("bodyWeightRecordedDate", DAY.toString());
        response.addProperty("bodyWeightSource", "SAME_DAY");
        fixture.request(1).success(response);
        assertEquals(ExerciseCaloriePreview.Status.READY, fixture.last().status);
        assertFalse(fixture.last().weightRequired);
    }

    @Test public void networkFailureIsAnEstimateErrorAndChangedInputCanTryAgain() {
        Fixture fixture = requested("20");
        fixture.request(0).error(ApiError.network(false));
        fixture.assertEmpty(ExerciseCaloriePreview.Status.ERROR);
        assertFalse(fixture.last().unauthorized);
        assertFalse(fixture.last().weightRequired);
        assertFalse(fixture.last().message.contains("저장 여부"));
        fixture.update("30");
        fixture.scheduler.advance(250);
        assertEquals(2, fixture.estimator.requests.size());
        fixture.request(1).success(response(MASTER, 30, "120", "70"));
        assertEquals(Integer.valueOf(120), fixture.last().calories);
    }

    @Test public void missingNullAndWronglyTypedResponseFieldsAreRejected() {
        String[] fields = {"exerciseMasterId", "durationMinutes", "estimatedCalories", "bodyWeightUsed"};
        for (String field : fields) {
            JsonObject missing = response(MASTER, 20, "80", "70");
            missing.remove(field);
            assertInvalidResponse(missing);
            JsonObject nullField = response(MASTER, 20, "80", "70");
            nullField.add(field, null);
            assertInvalidResponse(nullField);
            JsonObject stringField = response(MASTER, 20, "80", "70");
            stringField.addProperty(field, "70");
            assertInvalidResponse(stringField);
        }
        assertInvalidResponse(null);
    }

    @Test public void mismatchedMasterOrDurationResponsesAreRejected() {
        assertInvalidResponse(response(18, 20, "80", "70"));
        assertInvalidResponse(response(MASTER, 30, "80", "70"));
        JsonObject fractionalId = response(MASTER, 20, "80", "70");
        fractionalId.addProperty("exerciseMasterId", new BigDecimal("17.5"));
        assertInvalidResponse(fractionalId);
        JsonObject fractionalDuration = response(MASTER, 20, "80", "70");
        fractionalDuration.addProperty("durationMinutes", new BigDecimal("20.5"));
        assertInvalidResponse(fractionalDuration);
    }

    @Test public void fractionalNegativeOrOverflowCaloriesAndNonpositiveWeightsAreRejected() {
        for (String calories : new String[]{"80.5", "-1", "2147483648"})
            assertInvalidResponse(response(MASTER, 20, calories, "70"));
        for (String weight : new String[]{"0", "-1"})
            assertInvalidResponse(response(MASTER, 20, "80", weight));
    }

    @Test public void partialWeightMetadataIsRejectedInsteadOfSilentlyUsingLegacyDescription() {
        for (String field : new String[]{"bodyWeightRecordedDate", "bodyWeightSource"}) {
            JsonObject response = responseWithBasis(DAY, "SAME_DAY");
            response.remove(field);
            assertInvalidResponse(response);
        }
    }

    @Test public void nullOrWronglyTypedWeightMetadataIsRejected() {
        for (String field : new String[]{"bodyWeightRecordedDate", "bodyWeightSource"}) {
            for (String invalid : new String[]{"null", "true", "23", "{}", "[]"}) {
                JsonObject response = responseWithBasis(DAY, "SAME_DAY");
                response.add(field, JsonParser.parseString(invalid));
                assertInvalidResponse(response);
            }
        }
        JsonObject bothNull = responseWithBasis(DAY, "SAME_DAY");
        bothNull.add("bodyWeightRecordedDate", null);
        bothNull.add("bodyWeightSource", null);
        assertInvalidResponse(bothNull);
    }

    @Test public void malformedRecordedWeightDatesAreRejected() {
        for (String invalid : new String[]{"", "not-a-date", "2026-02-30", " " + DAY, DAY + "T12:00:00"}) {
            JsonObject response = responseWithBasis(DAY, "SAME_DAY");
            response.addProperty("bodyWeightRecordedDate", invalid);
            assertInvalidResponse(response);
        }
    }

    @Test public void unknownWeightSourcesAreRejectedRatherThanInventingABasis() {
        for (String invalid : new String[]{"", "LATEST", "INITIAL_PROFILE", "next_record", "NEXT_RECORD "}) {
            JsonObject response = responseWithBasis(DAY, "SAME_DAY");
            response.addProperty("bodyWeightSource", invalid);
            assertInvalidResponse(response);
        }
    }

    @Test public void recordedDateMustAgreeWithSourceRelativeToExerciseDate() {
        assertInvalidResponse(responseWithBasis(DAY.minusDays(1), "SAME_DAY"));
        assertInvalidResponse(responseWithBasis(DAY.plusDays(1), "SAME_DAY"));
        assertInvalidResponse(responseWithBasis(DAY, "PREVIOUS_RECORD"));
        assertInvalidResponse(responseWithBasis(DAY.plusDays(1), "PREVIOUS_RECORD"));
        assertInvalidResponse(responseWithBasis(DAY, "NEXT_RECORD"));
        assertInvalidResponse(responseWithBasis(DAY.minusDays(1), "NEXT_RECORD"));
    }

    @Test public void serverValidatedNextRecordIsAcceptedEvenWhenDeviceDateCallsItTomorrow() {
        // The server validates its own calendar. A device in another time zone can be a day behind.
        LocalDate serverRecordedDate = LocalDate.now().plusDays(1);
        Fixture fixture = requested("20");
        fixture.request(0).success(responseWithBasis(serverRecordedDate, "NEXT_RECORD"));
        assertEquals(ExerciseCaloriePreview.Status.READY, fixture.last().status);
        assertEquals(Integer.valueOf(156), fixture.last().calories);
        assertEquals(new BigDecimal("77.50"), fixture.last().bodyWeight);
        assertEquals(serverRecordedDate, fixture.last().bodyWeightRecordedDate);
        assertEquals(ExerciseCaloriePreview.WeightSource.NEXT_RECORD, fixture.last().bodyWeightSource);
        assertEquals(displayDate(serverRecordedDate) + " 체중 77.5 kg 기준\n이전 기록이 없어 가장 가까운 이후 체중으로 계산했어요.", fixture.last().description());
        assertFalse(fixture.last().weightRequired);
        assertFalse(fixture.last().unauthorized);
    }

    @Test public void invalidSessionBeforeInputDoesNotScheduleOrRequest() {
        Fixture fixture = new Fixture();
        fixture.sessionValid.set(false);
        fixture.update("20");
        fixture.assertUnauthorized();
        assertEquals(0, fixture.scheduler.jobs.size());
        assertEquals(0, fixture.estimator.requests.size());
    }

    @Test public void sessionReplacementDuringDelayPreventsNetworkRequest() {
        Fixture fixture = new Fixture();
        fixture.update("20");
        fixture.sessionValid.set(false);
        fixture.scheduler.advance(250);
        fixture.assertUnauthorized();
        assertEquals(0, fixture.estimator.requests.size());
    }

    @Test public void sessionReplacementBeforeSuccessRejectsAccountScopedEstimate() {
        Fixture fixture = requested("20");
        fixture.sessionValid.set(false);
        fixture.request(0).success(response(MASTER, 20, "80", "70"));
        fixture.assertUnauthorized();
        assertTrue(fixture.request(0).cancelled);
    }

    @Test public void sessionReplacementBeforeFailureRejectsOldAccountError() {
        Fixture fixture = requested("20");
        fixture.sessionValid.set(false);
        fixture.request(0).error(new ApiError(422, "OLD_ACCOUNT", "이전 계정 체중 없음"));
        fixture.assertUnauthorized();
        assertFalse(fixture.last().message.contains("이전 계정"));
        assertTrue(fixture.request(0).cancelled);
    }

    @Test public void authenticationAndChangedSessionErrorsRequireLogin() {
        for (ApiError error : new ApiError[]{ApiError.unauthorized(), ApiError.changed()}) {
            Fixture fixture = requested("20");
            fixture.request(0).error(error);
            fixture.assertUnauthorized();
            assertEquals(error.message, fixture.last().message);
        }
    }

    private static void assertInvalidResponse(JsonObject response) {
        Fixture fixture = requested("20");
        fixture.request(0).success(response);
        fixture.assertEmpty(ExerciseCaloriePreview.Status.ERROR);
        assertFalse(fixture.last().unauthorized);
        assertFalse(fixture.last().weightRequired);
    }

    private static Fixture requested(String minutes) {
        Fixture fixture = new Fixture();
        fixture.update(minutes);
        fixture.scheduler.advance(250);
        assertEquals(1, fixture.estimator.requests.size());
        return fixture;
    }

    private static JsonObject response(long master, int minutes, String calories, String weight) {
        JsonObject response = new JsonObject();
        response.addProperty("exerciseMasterId", master);
        response.addProperty("durationMinutes", minutes);
        response.addProperty("estimatedCalories", new BigDecimal(calories));
        response.addProperty("bodyWeightUsed", new BigDecimal(weight));
        return response;
    }

    private static JsonObject responseWithBasis(LocalDate recordedDate, String source) {
        JsonObject response = response(MASTER, 20, "156", "77.50");
        response.addProperty("bodyWeightRecordedDate", recordedDate.toString());
        response.addProperty("bodyWeightSource", source);
        return response;
    }

    private static String displayDate(LocalDate date) {
        return date.format(DateTimeFormatter.ofPattern("yyyy.M.d"));
    }

    private static final class Fixture {
        final FakeScheduler scheduler = new FakeScheduler();
        final FakeEstimator estimator = new FakeEstimator();
        final AtomicBoolean sessionValid = new AtomicBoolean(true);
        final List<ExerciseCaloriePreview.Snapshot> snapshots = new ArrayList<>();
        final ExerciseCaloriePreview preview = new ExerciseCaloriePreview(
                scheduler, estimator, sessionValid::get, snapshots::add);

        void update(String minutes) { preview.update(false, MASTER, DAY, minutes); }
        ExerciseCaloriePreview.Snapshot last() { return snapshots.get(snapshots.size() - 1); }
        PendingRequest request(int index) { return estimator.requests.get(index); }
        void assertEmpty(ExerciseCaloriePreview.Status status) {
            assertEquals(status, last().status);
            assertNull(last().calories);
            assertNull(last().bodyWeight);
            assertNull(last().bodyWeightRecordedDate);
            assertNull(last().bodyWeightSource);
            assertFalse(last().message.trim().isEmpty());
            assertEquals(last().message, last().description());
        }
        void assertUnauthorized() {
            assertEmpty(ExerciseCaloriePreview.Status.ERROR);
            assertTrue(last().unauthorized);
            assertFalse(last().weightRequired);
        }
    }

    private static final class FakeScheduler implements ExerciseCaloriePreview.Scheduler {
        final List<ScheduledJob> jobs = new ArrayList<>();
        long now;

        @Override public ExerciseCaloriePreview.Cancel schedule(Runnable action, long delayMillis) {
            ScheduledJob job = new ScheduledJob(action, now + delayMillis, delayMillis);
            jobs.add(job);
            return job;
        }

        void advance(long elapsedMillis) {
            now += elapsedMillis;
            for (ScheduledJob job : new ArrayList<>(jobs)) {
                if (!job.cancelled && !job.ran && job.deadline <= now) {
                    job.ran = true;
                    job.action.run();
                }
            }
        }
    }

    private static final class ScheduledJob implements ExerciseCaloriePreview.Cancel {
        final Runnable action;
        final long deadline, delay;
        boolean cancelled, ran;

        ScheduledJob(Runnable action, long deadline, long delay) {
            this.action = action; this.deadline = deadline; this.delay = delay;
        }
        @Override public void cancel() { cancelled = true; }
    }

    private static final class FakeEstimator implements ExerciseCaloriePreview.Estimator {
        final List<PendingRequest> requests = new ArrayList<>();

        @Override public ExerciseCaloriePreview.Cancel estimate(
                JsonObject request, HealthGateway.Callback<JsonObject> callback) {
            PendingRequest pending = new PendingRequest(request.deepCopy(), callback);
            requests.add(pending);
            return pending;
        }
    }

    private static final class PendingRequest implements ExerciseCaloriePreview.Cancel {
        final JsonObject body;
        final HealthGateway.Callback<JsonObject> callback;
        boolean cancelled;

        PendingRequest(JsonObject body, HealthGateway.Callback<JsonObject> callback) {
            this.body = body; this.callback = callback;
        }
        @Override public void cancel() { cancelled = true; }
        // Deliberately deliver after cancellation to verify the preview's own generation guard.
        void success(JsonObject response) { callback.onSuccess(response); }
        void error(ApiError error) { callback.onError(error); }
    }
}
