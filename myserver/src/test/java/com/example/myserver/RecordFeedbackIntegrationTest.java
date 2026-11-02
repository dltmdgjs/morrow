package com.example.myserver;

import com.example.myserver.domain.exercise.*;
import com.example.myserver.domain.food.*;
import com.example.myserver.domain.gamification.*;
import com.example.myserver.domain.member.Member;
import com.example.myserver.domain.weight.WeightRecord;
import com.example.myserver.dto.exercise.*;
import com.example.myserver.dto.food.*;
import com.example.myserver.dto.record.RecordFeedbackResponse;
import com.example.myserver.dto.weight.WeightRecordRequest;
import com.example.myserver.repository.*;
import com.example.myserver.service.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.*;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;

import static com.example.myserver.dto.record.RecordFeedbackResponse.Kind.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.when;

/** Isolated H2 mutation contract. No user database, AI provider, or application startup is involved. */
@SpringBootTest
@Transactional
class RecordFeedbackIntegrationTest {
    static final LocalDate TODAY = LocalDate.of(2026, 10, 24);
    static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    @Autowired MemberRepository members;
    @Autowired FoodRecordRepository rawFoods;
    @Autowired WeightRecordRepository rawWeights;
    @Autowired FoodMasterRepository foodMasters;
    @Autowired ExerciseMasterRepository exerciseMasters;
    @Autowired RewardEventRepository rewards;
    @Autowired FoodRecordService foods;
    @Autowired ExerciseRecordService exercises;
    @Autowired WeightRecordService weights;
    @Autowired GamificationService gamification;
    @Autowired ObjectMapper json;
    @MockitoBean Clock clock;
    Member member;

    @BeforeEach void setup() {
        when(clock.getZone()).thenReturn(SEOUL);
        when(clock.instant()).thenReturn(TODAY.atTime(12, 0).atZone(SEOUL).toInstant());
        member = members.save(new Member("feedback-" + UUID.randomUUID() + "@example.invalid", "fixture", "합성 회원"));
    }

    @Test void firstFoodReturnsFirstDailyAndFirstEverWithServerStreak() {
        var feedback = food(TODAY).recordFeedback();
        assertFirstDaily(feedback, 1);
        assertThat(feedback.firstEver()).isTrue();
    }

    @Test void firstManualExerciseCanCelebrateWithoutAWeightCalculation() {
        var feedback = exercise(TODAY).recordFeedback();
        assertFirstDaily(feedback, 1);
        assertThat(feedback.firstEver()).isTrue();
    }

    @Test void firstWeightCanCelebrate() {
        var feedback = weights.save(member.getId(), weight(TODAY)).recordFeedback();
        assertFirstDaily(feedback, 1);
        assertThat(feedback.firstEver()).isTrue();
    }

    @Test void oneDailyCelebrationCoversAllKindsAndAdditionalSavesAreSmall() {
        assertFirstDaily(food(TODAY).recordFeedback(), 1);
        var exercise = exercise(TODAY).recordFeedback();
        var weight = weights.save(member.getId(), weight(TODAY)).recordFeedback();
        assertThat(exercise.kind()).isEqualTo(SAVED);
        assertThat(weight.kind()).isEqualTo(SAVED);
        assertThat(exercise.firstEver()).isFalse();
        assertThat(weight.firstEver()).isFalse();
        assertThat(exercise.eventKey()).isNotEqualTo(weight.eventKey());
    }

    @Test void mixedPreviousDatesProduceActualConsecutiveDayCountNotSaveCount() {
        food(TODAY.minusDays(2));
        exercise(TODAY.minusDays(1));
        var feedback = weights.save(member.getId(), weight(TODAY)).recordFeedback();
        assertFirstDaily(feedback, 3);
        assertThat(feedback.firstEver()).isFalse();
        assertThat(food(TODAY).recordFeedback().currentStreak()).isEqualTo(3);
    }

    @Test void historicalAndFutureCreatesNeverClaimTodaysCelebration() {
        var historical = food(TODAY.minusDays(20)).recordFeedback();
        assertThat(historical.kind()).isEqualTo(SAVED);
        assertThat(historical.firstEver()).isTrue();
        assertThat(historical.recordDate()).isEqualTo(TODAY.minusDays(20));
        assertThat(historical.currentStreak()).isZero();
        var future = exercise(TODAY.plusDays(1)).recordFeedback();
        assertThat(future.kind()).isEqualTo(SAVED);
        assertThat(future.firstEver()).isFalse();
        assertThat(future.today()).isEqualTo(TODAY);
    }

    @Test void futureOnlyLegacyHistoryPreventsIncorrectFirstEverCopy() {
        rawFoods.save(rawFood(TODAY.plusDays(2)));
        var feedback = exercise(TODAY).recordFeedback();
        assertFirstDaily(feedback, 1);
        assertThat(feedback.firstEver()).isFalse();
    }

    @Test void legacySameDayDataWithoutRewardsOrAchievementsDoesNotCelebrateAgain() {
        rawFoods.save(rawFood(TODAY));
        var feedback = exercise(TODAY).recordFeedback();
        assertThat(feedback.kind()).isEqualTo(SAVED);
        assertThat(feedback.firstEver()).isFalse();
        assertThat(feedback.currentStreak()).isOne();
    }

    @Test void deletingAllRecordsAndRegisteringAgainCannotReplayFirstDailyOrFirstEver() {
        var original = food(TODAY);
        foods.delete(member.getId(), original.id());
        var feedback = exercise(TODAY).recordFeedback();
        assertThat(feedback.kind()).isEqualTo(SAVED);
        assertThat(feedback.firstEver()).isFalse();
    }

    @Test void weightPostUpsertAndExplicitUpdatesReturnUpdated() {
        var original = weights.save(member.getId(), weight(TODAY));
        assertThat(weights.save(member.getId(), weight(TODAY)).recordFeedback().kind()).isEqualTo(UPDATED);
        var moved = weights.update(member.getId(), original.id(), weight(TODAY.minusDays(1)));
        assertThat(moved.recordFeedback().kind()).isEqualTo(UPDATED);
        assertThat(moved.recordFeedback().firstEver()).isFalse();
    }

    @Test void movingHistoricalFoodAndExerciseToTodayIsAnEditNotACreationCelebration() {
        var food = food(TODAY.minusDays(1));
        var exercise = exercise(TODAY.minusDays(1));
        assertThat(foods.update(member.getId(), food.id(), foodRequest(TODAY)).recordFeedback().kind()).isEqualTo(UPDATED);
        assertThat(exercises.update(member.getId(), exercise.id(), exerciseRequest(TODAY)).recordFeedback().kind()).isEqualTo(UPDATED);
        // Actual records, even without today's reward, prevent the next creation from claiming first.
        assertThat(food(TODAY).recordFeedback().kind()).isEqualTo(SAVED);
    }

    @Test void photoBatchEmitsExactlyOneFeedbackAndGetNeverReplaysIt() {
        var a = foodMaster(7_901, "합성 밥");
        var b = foodMaster(7_902, "합성 반찬");
        var response = foods.createBatchFromMaster(member.getId(), new FoodMasterBatchRecordRequest(TODAY,
                MealType.LUNCH, List.of(new FoodMasterBatchItemRequest(a.getId(), BigDecimal.valueOf(150)),
                new FoodMasterBatchItemRequest(b.getId(), BigDecimal.valueOf(60)))));
        assertThat(response).hasSize(2);
        assertFirstDaily(response.get(0).recordFeedback(), 1);
        assertThat(response.get(1).recordFeedback()).isNull();
        assertThat(foods.date(member.getId(), TODAY, null)).allSatisfy(row -> assertThat(row.recordFeedback()).isNull());
    }

    @Test void masterFoodAndExerciseUpdatesPreserveNutritionWhileReturningUpdated() {
        var master = foodMaster(7_903, "합성 음식");
        var food = foods.createFromMaster(member.getId(), new FoodMasterRecordRequest(TODAY, MealType.LUNCH,
                master.getId(), BigDecimal.valueOf(100)));
        assertFirstDaily(food.recordFeedback(), 1);
        assertThat(foods.updateFromMaster(member.getId(), food.id(), new FoodMasterRecordRequest(TODAY,
                MealType.LUNCH, master.getId(), BigDecimal.valueOf(200))).recordFeedback().kind()).isEqualTo(UPDATED);
        rawWeights.save(new WeightRecord(member, TODAY.minusDays(1), BigDecimal.valueOf(70)));
        var exerciseMaster = exerciseMasters.save(new ExerciseMaster(8_901L, "합성 걷기", "합성걷기",
                ExerciseCategory.CARDIO, BigDecimal.valueOf(3.5), ExerciseInputType.DURATION, true));
        var exercise = exercises.createFromMaster(member.getId(), new ExerciseMasterRecordRequest(TODAY,
                exerciseMaster.getId(), 20));
        assertThat(exercise.recordFeedback().kind()).isEqualTo(SAVED);
        assertThat(exercise.caloriesBurned()).isEqualTo(86);
        assertThat(exercises.updateFromMaster(member.getId(), exercise.id(), new ExerciseMasterRecordRequest(TODAY,
                exerciseMaster.getId(), 30)).recordFeedback().kind()).isEqualTo(UPDATED);
    }

    @Test void eachAccountHasItsOwnDailyAndFirstEverDecision() {
        food(TODAY);
        var other = members.save(new Member("feedback-other-" + UUID.randomUUID() + "@example.invalid", "fixture", "다른 합성 회원"));
        var feedback = foods.create(other.getId(), foodRequest(TODAY)).recordFeedback();
        assertFirstDaily(feedback, 1);
        assertThat(feedback.firstEver()).isTrue();
    }

    @Test void missionRewardsDoNotPretendAHealthRecordAlreadyExists() {
        rewards.save(new RewardEvent(member, RewardType.DAILY_MISSION, TODAY, 10, clock.instant()));
        var feedback = food(TODAY).recordFeedback();
        assertFirstDaily(feedback, 1);
        assertThat(feedback.firstEver()).isTrue();
    }

    @Test void queryResponsesOmitTransientFeedbackWithoutChangingOtherNullableFields() {
        food(TODAY);
        exercise(TODAY);
        weights.save(member.getId(), weight(TODAY));
        var foodJson = json.valueToTree(foods.date(member.getId(), TODAY, null).get(0));
        var exerciseJson = json.valueToTree(exercises.date(member.getId(), TODAY).get(0));
        var weightJson = json.valueToTree(weights.getDate(member.getId(), TODAY).orElseThrow());
        assertThat(foodJson.has("recordFeedback")).isFalse();
        assertThat(exerciseJson.has("recordFeedback")).isFalse();
        assertThat(weightJson.has("recordFeedback")).isFalse();
        assertThat(foodJson.path("foodMasterId").isNull()).isTrue();
        assertThat(exerciseJson.path("exerciseMasterId").isNull()).isTrue();
        assertThat(weightJson.path("differenceFromPrevious").isNull()).isTrue();
    }

    @Test void koreanDateDoesNotDependOnInjectedClockZone() {
        when(clock.getZone()).thenReturn(ZoneOffset.UTC);
        when(clock.instant()).thenReturn(Instant.parse("2026-10-23T16:00:00Z")); // 24th 01:00 in Seoul.
        assertFirstDaily(food(TODAY).recordFeedback(), 1);
    }

    @Test void aMutationCrossingMidnightDoesNotReturnStaleFirstDaily() {
        var locked = gamification.lockMember(member.getId());
        var pending = gamification.prepareRecordFeedback(locked, TODAY);
        when(clock.instant()).thenReturn(TODAY.plusDays(1).atStartOfDay(SEOUL).toInstant());
        var feedback = gamification.createdFeedback(pending, 1);
        assertThat(feedback.kind()).isEqualTo(SAVED);
        assertThat(feedback.today()).isEqualTo(TODAY.plusDays(1));
    }

    private void assertFirstDaily(RecordFeedbackResponse feedback, int streak) {
        assertThat(feedback.kind()).isEqualTo(FIRST_DAILY);
        assertThat(feedback.eventKey()).isEqualTo("record-day:" + TODAY);
        assertThat(feedback.recordDate()).isEqualTo(TODAY);
        assertThat(feedback.today()).isEqualTo(TODAY);
        assertThat(feedback.currentStreak()).isEqualTo(streak);
    }
    private FoodRecordResponse food(LocalDate date) { return foods.create(member.getId(), foodRequest(date)); }
    private ExerciseRecordResponse exercise(LocalDate date) { return exercises.create(member.getId(), exerciseRequest(date)); }
    private FoodRecordRequest foodRequest(LocalDate date) { return new FoodRecordRequest(date, MealType.LUNCH, "합성 음식",
            BigDecimal.valueOf(100), 100, BigDecimal.TEN, BigDecimal.valueOf(5), BigDecimal.valueOf(3)); }
    private ExerciseRecordRequest exerciseRequest(LocalDate date) { return new ExerciseRecordRequest(date, "합성 걷기", 20, 80); }
    private WeightRecordRequest weight(LocalDate date) { return new WeightRecordRequest(date, BigDecimal.valueOf(70)); }
    private FoodRecord rawFood(LocalDate date) { var r = foodRequest(date); return new FoodRecord(member, date, r.mealType(),
            r.foodName(), r.amount(), r.calories(), r.carbohydrate(), r.protein(), r.fat()); }
    private FoodMaster foodMaster(long row, String name) { return foodMasters.save(new FoodMaster("feedback", row, name, name,
            BigDecimal.valueOf(100), FoodUnit.G, BigDecimal.valueOf(100), BigDecimal.valueOf(100),
            BigDecimal.valueOf(20), BigDecimal.valueOf(10), BigDecimal.valueOf(5), null, null, null)); }
}
