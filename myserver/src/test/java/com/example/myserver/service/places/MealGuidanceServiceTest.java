package com.example.myserver.service.places;

import com.example.myserver.dto.places.NearbyRecommendationsResponse.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class MealGuidanceServiceTest {
    private static final LocalDate TODAY = LocalDate.of(2026, 10, 11);
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final String BALANCED = "{\"directions\":[{\"directionId\":\"BALANCED_MEAL\",\"evidenceIds\":[\"SAVED_GOAL\"]}]}";
    private final MealGuidanceGenerator generator = mock(MealGuidanceGenerator.class);
    private final ObjectMapper json = new ObjectMapper();
    private MealGuidanceService service;
    @AfterEach void close() { if (service != null) service.close(); }

    @Test void disabledMissingUnsupportedConsentAndUnsupportedGoalsNeverContactAI() {
        service = service(false, Clock.fixed(TODAY.atStartOfDay(SEOUL).toInstant(), SEOUL));
        assertThat(service.generate(1L, 1, context(1800, false, false, "0"))).extracting(MealGuidance::status).isEqualTo("DISABLED");
        service.close(); service = service(true, Clock.fixed(TODAY.atStartOfDay(SEOUL).toInstant(), SEOUL));
        for (Integer consent : new Integer[]{null, 0, 3})
            assertThat(service.generate(1L, consent, context(1800, false, false, "0")).status()).isEqualTo("NOT_CONSENTED");
        Personalization original = context(1800, false, false, "0");
        var unsupported = new Personalization("GOAL_REVIEW_REQUIRED", TODAY, 300, null, null, null,
                original.today(), original.recent(), "NONE", List.of(), List.of());
        assertThat(service.generate(1L, 1, unsupported).status()).isEqualTo("INSUFFICIENT_RECORDS");
        verifyNoInteractions(generator);
    }

    @Test void inputAllowlistOmitsAccountDatesRawWeightAndEveryGoogleOrLocationField() throws Exception {
        service = service(true, Clock.fixed(TODAY.atStartOfDay(SEOUL).toInstant(), SEOUL));
        when(generator.generate(any())).thenReturn(BALANCED);
        service.generate(947L, 1, context(1800, true, true, "23.0"));
        var captured = ArgumentCaptor.forClass(MealGuidanceInput.class); verify(generator).generate(captured.capture());
        var input = json.valueToTree(captured.getValue());
        assertThat(input.fieldNames()).toIterable().containsExactly("savedDailyCalorieGoal", "today", "recent", "weightGoalDirection", "evidence");
        assertThat(input.path("weightGoalDirection").asText()).isEqualTo("LOSE");
        String wire = json.writeValueAsString(input);
        for (String forbidden : List.of("memberId", "name", "email", "latitude", "longitude", "radiusMeters", "placeId", "photos", "reviews",
                "rating", "google", "goalWeight", "latestWeight", "asOfDate", "startDate", "endDate", "947")) assertThat(wire).doesNotContain(forbidden);
        assertThat(input.path("recent").path("foodRecordedDays").asInt()).isEqualTo(2);
        assertThat(input.path("recent").path("averageCaloriesPerRecordedDay").decimalValue()).isEqualByComparingTo("600");
    }

    @Test void missingFoodIsUnknownNotZeroAndDoesNotInventDeficiency() {
        service = service(true, Clock.fixed(TODAY.atStartOfDay(SEOUL).toInstant(), SEOUL));
        when(generator.generate(any())).thenReturn(BALANCED);
        var result = service.generate(1L, 1, context(1800, false, false, "0"));
        assertThat(result.status()).isEqualTo("READY");
        var captured = ArgumentCaptor.forClass(MealGuidanceInput.class); verify(generator).generate(captured.capture());
        assertThat(captured.getValue().today().calories()).isNull(); assertThat(captured.getValue().today().protein()).isNull();
        assertThat(captured.getValue().recent().averageCaloriesPerRecordedDay()).isNull();
        assertThat(captured.getValue().evidence()).extracting(MealGuidanceInput.Evidence::id).doesNotContain("TODAY_FOOD", "RECENT_FOOD", "TODAY_EXERCISE");
        assertThat(result.directions().get(0).reason()).doesNotContain("부족", "초과", "남은", "1/3", "50:20:30");
    }

    @Test void cacheReusesEquivalentSnapshotsAcrossRefreshButChangesOnGoalFoodExerciseOrAccount() {
        service = service(true, Clock.fixed(TODAY.atStartOfDay(SEOUL).toInstant(), SEOUL));
        when(generator.generate(any())).thenReturn(BALANCED);
        var first = service.generate(1L, 1, context(1800, true, false, "23.0"));
        assertThat(service.generate(1L, 1, context(1800, true, false, "23.00"))).isSameAs(first);
        service.generate(1L, 1, context(2000, true, false, "23"));
        service.generate(1L, 1, context(1800, true, false, "45"));
        service.generate(1L, 1, context(1800, true, true, "23"));
        service.generate(2L, 1, context(1800, true, false, "23"));
        verify(generator, times(5)).generate(any());
    }

    @Test void cacheExpiresAfterFifteenMinutesAndUsesSeoulDateNotClientDate() {
        AtomicReference<Instant> time = new AtomicReference<>(Instant.parse("2026-10-10T14:58:00Z"));
        Clock clock = mock(Clock.class); when(clock.instant()).thenAnswer(ignored -> time.get());
        service = service(true, clock); when(generator.generate(any())).thenReturn(BALANCED);
        service.generate(1L, 1, context(1800, true, false, "23"));
        time.set(Instant.parse("2026-10-10T15:02:00Z")); // Four minutes later is a new Seoul day.
        service.generate(1L, 1, context(1800, true, false, "23"));
        time.set(Instant.parse("2026-10-10T15:16:59Z")); service.generate(1L, 1, context(1800, true, false, "23"));
        verify(generator, times(2)).generate(any());
        time.set(Instant.parse("2026-10-10T15:17:00Z")); service.generate(1L, 1, context(1800, true, false, "23"));
        verify(generator, times(3)).generate(any());
    }

    @Test void differentGoalsAndExerciseRecordsCanProduceDifferentDirectionsAndReasons() {
        service = service(true, Clock.fixed(TODAY.atStartOfDay(SEOUL).toInstant(), SEOUL));
        when(generator.generate(any())).thenAnswer(call -> ((MealGuidanceInput) call.getArgument(0)).today().exerciseRecorded()
                ? "{\"directions\":[{\"directionId\":\"EXERCISE_RECOVERY\",\"evidenceIds\":[\"TODAY_EXERCISE\"]}]}"
                : "{\"directions\":[{\"directionId\":\"FLEXIBLE_PORTION\",\"evidenceIds\":[\"SAVED_GOAL\",\"TODAY_FOOD\"]}]}" );
        var lighter = service.generate(1L, 1, context(1800, true, false, "23"));
        var active = service.generate(1L, 1, context(2300, true, true, "30"));
        assertThat(lighter.directions().get(0).id()).isEqualTo("FLEXIBLE_PORTION");
        assertThat(lighter.directions().get(0).reason()).contains("1800 kcal", "오늘 음식");
        assertThat(active.directions().get(0).id()).isEqualTo("EXERCISE_RECOVERY");
        assertThat(active.directions().get(0).reason()).contains("오늘 운동", "30분");
    }

    @Test void validatedFourEvidenceSelectionWorksWithoutFreeModelProse() {
        service = service(true, Clock.fixed(TODAY.atStartOfDay(SEOUL).toInstant(), SEOUL));
        when(generator.generate(any())).thenReturn("{\"directions\":[{\"directionId\":\"BALANCED_MEAL\",\"evidenceIds\":[\"SAVED_GOAL\",\"TODAY_FOOD\",\"RECENT_FOOD\",\"WEIGHT_LOSS_GOAL\"]}]}");
        assertThat(service.generate(1L, 1, context(1800, true, false, "23")).status()).isEqualTo("READY");
    }

    @Test void validEmptySelectionIsInsufficientRecordsRatherThanProviderFailureAndIsReusedWithoutRetry() {
        service = service(true, Clock.fixed(TODAY.atStartOfDay(SEOUL).toInstant(), SEOUL));
        when(generator.generate(any())).thenReturn("{\"directions\":[]}");
        var snapshot = context(1800, false, false, "0");
        var result = service.generate(1L, 1, snapshot);
        assertThat(result.status()).isEqualTo("INSUFFICIENT_RECORDS");
        assertThat(result.directions()).isEmpty();
        assertThat(MealGuidanceService.searchTypes(result)).isEmpty();
        assertThat(result.summary()).doesNotContain("가져오지 못했어요");
        assertThat(service.generate(1L, 1, snapshot)).isSameAs(result);
        verify(generator, times(1)).generate(any());
    }

    @Test void hallucinatedMenusNutritionUnsupportedEvidenceDuplicateOrIrrelevantDirectionsAreDiscarded() {
        service = service(true, Clock.fixed(TODAY.atStartOfDay(SEOUL).toInstant(), SEOUL));
        List<String> invalid = List.of("{}", "{\"directions\":null}", "{\"directions\":{}}", "{\"directions\":[],\"menu\":\"invented\"}",
                "{\"directions\":[{\"directionId\":\"BALANCED_MEAL\",\"evidenceIds\":[\"GPS\"]}]}",
                "{\"directions\":[{\"directionId\":\"EXERCISE_RECOVERY\",\"evidenceIds\":[\"SAVED_GOAL\"]}]}",
                "{\"directions\":[{\"directionId\":\"PROTEIN_OPTIONS\",\"evidenceIds\":[\"SAVED_GOAL\"]}]}",
                "{\"directions\":[{\"directionId\":\"BALANCED_MEAL\",\"evidenceIds\":[\"SAVED_GOAL\",\"SAVED_GOAL\"]}]}",
                "{\"directions\":[{\"directionId\":\"BALANCED_MEAL\",\"evidenceIds\":[\"SAVED_GOAL\"],\"calories\":100}]}",
                BALANCED + " {}", "{\"directions\":[],\"directions\":[]}");
        for (int index = 0; index < invalid.size(); index++) {
            when(generator.generate(any())).thenReturn(invalid.get(index));
            assertThat(service.generate((long) index + 1, 1, context(1800, false, false, "0")).status()).isEqualTo("UNAVAILABLE");
        }
    }

    @Test void exerciseRecoveryCannotUseOnlyAWorkoutEarlierInTheWeek() {
        service = service(true, Clock.fixed(TODAY.atStartOfDay(SEOUL).toInstant(), SEOUL));
        var original = context(1800, false, false, "0");
        var recentExercise = new Recent(TODAY.minusDays(6), TODAY, 7, 0, null, null, null, null, 1, 20);
        var snapshot = new Personalization("READY", TODAY, 1800, null, null, null, original.today(), recentExercise, "NONE", List.of(), List.of());
        when(generator.generate(any())).thenReturn("{\"directions\":[{\"directionId\":\"EXERCISE_RECOVERY\",\"evidenceIds\":[\"RECENT_EXERCISE\"]}]}");
        assertThat(service.generate(1L, 1, snapshot).status()).isEqualTo("UNAVAILABLE");
    }

    @Test void failureIsNotRetriedByRefreshAndTimeoutDoesNotBlockOrdinarySearch() {
        service = new MealGuidanceService(generator, json, Clock.fixed(TODAY.atStartOfDay(SEOUL).toInstant(), SEOUL), true, Duration.ofMillis(100));
        when(generator.generate(any())).thenAnswer(call -> { Thread.sleep(10000); return BALANCED; });
        long started = System.nanoTime();
        assertThat(service.generate(1L, 1, context(1800, false, false, "0")).status()).isEqualTo("UNAVAILABLE");
        assertThat(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)).isLessThan(1000);
        assertThat(service.generate(1L, 1, context(1800, false, false, "0")).status()).isEqualTo("UNAVAILABLE");
        verify(generator).generate(any());
    }

    @Test void simultaneousSameSnapshotCoalescesIntoOneProviderAttempt() throws Exception {
        service = service(true, Clock.fixed(TODAY.atStartOfDay(SEOUL).toInstant(), SEOUL));
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        when(generator.generate(any())).thenAnswer(call -> { entered.countDown(); release.await(2, TimeUnit.SECONDS); return BALANCED; });
        var callers = Executors.newFixedThreadPool(2);
        try {
            var first = callers.submit(() -> service.generate(1L, 1, context(1800, false, false, "0")));
            assertThat(entered.await(1, TimeUnit.SECONDS)).isTrue();
            var second = callers.submit(() -> service.generate(1L, 1, context(1800, false, false, "0")));
            release.countDown();
            assertThat(first.get(2, TimeUnit.SECONDS).status()).isEqualTo("READY");
            assertThat(second.get(2, TimeUnit.SECONDS).status()).isEqualTo("READY"); verify(generator).generate(any());
        } finally { release.countDown(); callers.shutdownNow(); }
    }

    private MealGuidanceService service(boolean enabled, Clock clock) { return new MealGuidanceService(generator, json, clock, enabled, Duration.ofSeconds(5)); }
    static Personalization context(int goal, boolean food, boolean exercise, String protein) {
        return new Personalization("READY", TODAY, goal, new BigDecimal("70"), TODAY, new BigDecimal("65"),
                new Today(food, food ? 1 : 0, food ? 600L : null, food ? new BigDecimal("60") : null,
                        food ? new BigDecimal(protein) : null, food ? new BigDecimal("20") : null, exercise, exercise ? 30L : null),
                new Recent(TODAY.minusDays(6), TODAY, 7, food ? 2 : 0, food ? new BigDecimal("600") : null,
                        food ? new BigDecimal("60") : null, food ? new BigDecimal(protein) : null,
                        food ? new BigDecimal("20") : null, exercise ? 1 : 0, exercise ? 30 : 0), "NONE", List.of(), List.of());
    }
}
