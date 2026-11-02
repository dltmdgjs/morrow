package com.example.myserver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.example.myserver.domain.exercise.ExerciseRecord;
import com.example.myserver.domain.food.FoodRecord;
import com.example.myserver.domain.food.MealType;
import com.example.myserver.domain.member.ActivityLevel;
import com.example.myserver.domain.member.Gender;
import com.example.myserver.domain.member.Member;
import com.example.myserver.domain.weight.WeightRecord;
import com.example.myserver.repository.ExerciseRecordRepository;
import com.example.myserver.repository.FoodRecordRepository;
import com.example.myserver.repository.MemberRepository;
import com.example.myserver.repository.WeightRecordRepository;
import com.example.myserver.service.MemberService;
import com.example.myserver.service.RecordAnalysisService;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

/** Local H2 only: verifies full SQL aggregation rather than mocked limited record lists. */
@DataJpaTest(showSql = false)
class RecordAnalysisRepositoryIntegrationTest {
    private static final LocalDate START = LocalDate.of(2026, 10, 1);
    private static final LocalDate END = START.plusDays(30);
    @Autowired MemberRepository members;
    @Autowired FoodRecordRepository foods;
    @Autowired ExerciseRecordRepository exercises;
    @Autowired WeightRecordRepository weights;

    @Test void aFullMonthIncludesMoreThanTwoHundredRowsAndExcludesOtherMembersAndOutsideDates() throws Exception {
        Member member = members.save(new Member("month-analysis@example.com", "unused", "회원",
                Gender.FEMALE, 30, new BigDecimal("165"), new BigDecimal("60"), 1800, ActivityLevel.MODERATE));
        Member other = members.save(new Member("other-analysis@example.com", "unused", "다른회원"));
        for (LocalDate date = START; !date.isAfter(END); date = date.plusDays(1)) {
            for (int row = 0; row < 10; row++) food(member, date, 100, "1.25", "2.50", "0.75");
            for (int row = 0; row < 8; row++) exercise(member, date, 3, 4);
        }
        food(other, START, 999999, "999", "999", "999");
        exercise(other, END, 999999, 999999);
        food(member, START.minusDays(1), 999999, "999", "999", "999");
        food(member, END.plusDays(1), 999999, "999", "999", "999");
        exercise(member, START.minusDays(1), 999999, 999999);
        exercise(member, END.plusDays(1), 999999, 999999);

        var result = service(member).get(member.getId(), START, END);
        assertThat(result.startDate()).isEqualTo(START);
        assertThat(result.endDate()).isEqualTo(END);
        assertThat(result.totalDays()).isEqualTo(31);
        assertThat(result.days()).hasSize(31).allSatisfy(day -> {
            assertThat(day.foodRecordCount()).isEqualTo(10);
            assertThat(day.exerciseRecordCount()).isEqualTo(8);
            assertThat(day.consumedCalories()).isEqualTo(1000L);
            assertThat(day.carbohydrate()).isEqualByComparingTo("12.50");
            assertThat(day.protein()).isEqualByComparingTo("25.00");
            assertThat(day.fat()).isEqualByComparingTo("7.50");
            assertThat(day.exerciseMinutes()).isEqualTo(24L);
            assertThat(day.burnedCalories()).isEqualTo(32L);
        });
        assertThat(result.days().get(0).date()).isEqualTo(START);
        assertThat(result.days().get(30).date()).isEqualTo(END);
        assertThat(result.totals().foodRecordCount()).isEqualTo(310);
        assertThat(result.totals().exerciseRecordCount()).isEqualTo(248);
        assertThat(result.totals().consumedCalories()).isEqualTo(31000L);
        assertThat(result.totals().carbohydrate()).isEqualByComparingTo("387.50");
        assertThat(result.totals().protein()).isEqualByComparingTo("775.00");
        assertThat(result.totals().fat()).isEqualByComparingTo("232.50");
        assertThat(result.totals().exerciseMinutes()).isEqualTo(744L);
        assertThat(result.totals().burnedCalories()).isEqualTo(992L);
        assertThat(result.totals().foodRecordedDays()).isEqualTo(31);
        assertThat(result.totals().exerciseRecordedDays()).isEqualTo(31);
        assertThat(result.profile().profileCompleted()).isTrue();
        assertThat(result.profile().dailyCalorieGoal()).isEqualTo(1800);
        assertThat(result.profile().goalWeight()).isEqualByComparingTo("60");
        assertThat(result.profile().currentPeriodLatestWeight()).isNull();
        assertThat(result.context().foodObservations()).hasSize(40).allSatisfy(value -> {
            assertThat(value.name()).isEqualTo("기록"); assertThat(value.mealType()).isEqualTo("LUNCH");
            assertThat(value.date()).isBetween(START, END);
        });
        assertThat(result.context().exerciseObservations()).hasSize(20).allSatisfy(value -> {
            assertThat(value.name()).isEqualTo("운동"); assertThat(value.durationMinutes()).isEqualTo(3);
            assertThat(value.date()).isBetween(START, END);
        });
        assertThat(result.context().foodObservationCount()).isEqualTo(310);
        assertThat(result.context().foodObservationsTruncated()).isTrue();
        assertThat(result.context().exerciseObservationCount()).isEqualTo(248);
        assertThat(result.context().exerciseObservationsTruncated()).isTrue();
        assertThat(result.context().meals()).singleElement().satisfies(meal -> {
            assertThat(meal.mealType()).isEqualTo("LUNCH"); assertThat(meal.recordedDays()).isEqualTo(31);
            assertThat(meal.recordCount()).isEqualTo(310); assertThat(meal.calories()).isEqualTo(31000L);
            assertThat(meal.protein()).isEqualByComparingTo("775");
        });
        // A prior-day row excluded from this month is included only in the explicitly dated comparison.
        assertThat(result.context().previousPeriod().startDate()).isEqualTo(START.minusDays(31));
        assertThat(result.context().previousPeriod().endDate()).isEqualTo(START.minusDays(1));
        assertThat(result.context().previousPeriod().totals().foodRecordCount()).isEqualTo(1);
        assertThat(result.context().previousPeriod().totals().exerciseRecordCount()).isEqualTo(1);
        var encoded = JsonMapper.builder().addModule(new JavaTimeModule()).disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS).build().writeValueAsString(result);
        assertThat(encoded.length()).isLessThan(32_000);
        assertThat(encoded).doesNotContain("month-analysis@example.com", "other-analysis@example.com", "다른회원", "memberId");
    }

    @Test void independentFoodAndExerciseDaysPreserveUnknownValuesAndObservedZero() {
        Member member = members.save(new Member("gaps-analysis@example.com", "unused", "회원"));
        food(member, START, 0, "0", "0", "0");
        exercise(member, END, 0, 0);
        var result = service(member).get(member.getId(), START, END);
        assertThat(result.days().get(0).foodRecordCount()).isEqualTo(1);
        assertThat(result.days().get(0).consumedCalories()).isZero();
        assertThat(result.days().get(0).burnedCalories()).isNull();
        assertThat(result.days().get(1).consumedCalories()).isNull();
        assertThat(result.days().get(1).exerciseMinutes()).isNull();
        assertThat(result.days().get(30).consumedCalories()).isNull();
        assertThat(result.days().get(30).exerciseRecordCount()).isEqualTo(1);
        assertThat(result.days().get(30).exerciseMinutes()).isZero();
        assertThat(result.days().get(30).burnedCalories()).isZero();
        assertThat(result.totals().foodRecordedDays()).isEqualTo(1);
        assertThat(result.totals().exerciseRecordedDays()).isEqualTo(1);
        assertThat(result.totals().foodRecordCount()).isEqualTo(1);
        assertThat(result.totals().exerciseRecordCount()).isEqualTo(1);
        assertThat(result.totals().consumedCalories()).isZero();
        assertThat(result.totals().exerciseMinutes()).isZero();
        assertThat(result.totals().burnedCalories()).isZero();
    }

    @Test void contextualMealGroupsAndWeightRemainMemberAndDateScoped() {
        Member owner = members.save(new Member("context-analysis@example.com", "unused", "회원",
                Gender.FEMALE, 30, new BigDecimal("165"), new BigDecimal("60"), 1800, ActivityLevel.MODERATE));
        Member other = members.save(new Member("context-other@example.com", "unused", "다른회원"));
        foods.save(new FoodRecord(owner, START, MealType.BREAKFAST, "달걀", BigDecimal.ONE, 100,
                new BigDecimal("1"), new BigDecimal("10"), new BigDecimal("5")));
        foods.save(new FoodRecord(owner, END, MealType.DINNER, "국밥", BigDecimal.ONE, 700,
                new BigDecimal("90"), new BigDecimal("20"), new BigDecimal("15")));
        food(other, END, 9999, "999", "999", "999");
        exercises.save(new ExerciseRecord(owner, END, "러닝", 25, 200));
        weights.save(new WeightRecord(owner, START.minusDays(1), new BigDecimal("70")));
        weights.save(new WeightRecord(owner, END, new BigDecimal("64")));
        weights.save(new WeightRecord(owner, END.plusDays(1), new BigDecimal("59")));
        weights.save(new WeightRecord(other, END, new BigDecimal("999")));

        var context = service(owner).get(owner.getId(), START, END).context();
        assertThat(context.meals()).hasSize(2).allSatisfy(meal -> assertThat(meal.recordedDays()).isEqualTo(1));
        assertThat(context.meals()).extracting(value -> value.mealType()).containsExactlyInAnyOrder("BREAKFAST", "DINNER");
        assertThat(context.meals()).extracting(value -> value.calories()).containsExactlyInAnyOrder(100L, 700L);
        assertThat(context.foodObservations()).extracting(value -> value.name()).containsExactly("국밥", "달걀");
        assertThat(context.exerciseObservations()).singleElement().satisfies(value -> {
            assertThat(value.name()).isEqualTo("러닝"); assertThat(value.durationMinutes()).isEqualTo(25);
            assertThat(value.caloriesBurned()).isEqualTo(200);
        });
        assertThat(context.weight().currentWeight()).isEqualByComparingTo("64");
        assertThat(context.weight().recordedDate()).isEqualTo(END); assertThat(context.weight().goalDirection()).isEqualTo("LOSS");
    }

    @Test void weightTrendUsesOnlyThisMembersActualInPeriodMeasurementsWithoutFillingGaps() throws Exception {
        Member owner = members.save(new Member("weight-month-owner@example.invalid", "unused", "회원",
                Gender.FEMALE, 31, new BigDecimal("167"), new BigDecimal("67"), 1900, ActivityLevel.LIGHT));
        Member other = members.save(new Member("weight-month-other@example.invalid", "unused", "다른회원"));
        weights.save(new WeightRecord(owner, START.minusDays(1), new BigDecimal("74")));
        weights.save(new WeightRecord(owner, START.plusDays(2), new BigDecimal("72.4")));
        weights.save(new WeightRecord(owner, START.plusDays(9), new BigDecimal("72")));
        weights.save(new WeightRecord(owner, END.minusDays(2), new BigDecimal("71.2")));
        weights.save(new WeightRecord(owner, END.plusDays(1), new BigDecimal("70")));
        weights.save(new WeightRecord(other, START, new BigDecimal("99")));

        var result = service(owner).get(owner.getId(), START, END);
        var weight = result.context().weight();
        assertThat(weight.observations()).hasSize(3);
        assertThat(weight.observations()).extracting(value -> value.date())
                .containsExactly(START.plusDays(2), START.plusDays(9), END.minusDays(2));
        assertThat(weight.trend().firstDate()).isEqualTo(START.plusDays(2));
        assertThat(weight.trend().lastDate()).isEqualTo(END.minusDays(2));
        assertThat(weight.trend().firstWeight()).isEqualByComparingTo("72.4");
        assertThat(weight.trend().lastWeight()).isEqualByComparingTo("71.2");
        assertThat(weight.trend().change()).isEqualByComparingTo("-1.2");
        assertThat(weight.trend().recordedDays()).isEqualTo(3);
        assertThat(weight.trend().goalWeight()).isEqualByComparingTo("67");
        assertThat(weight.trend().goalProgress()).isEqualTo("TOWARD");
        assertThat(weight.currentWeight()).isEqualByComparingTo("71.2");
        var encoded = JsonMapper.builder().addModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS).build().writeValueAsString(result);
        assertThat(encoded).doesNotContain("weight-month-owner", "weight-month-other", "memberId", "email");
        assertThat(weights.findByMemberIdAndDateBetweenOrderByDateAsc(owner.getId(), START.minusDays(1), END.plusDays(1))).hasSize(5);
    }

    private RecordAnalysisService service(Member member) {
        MemberService service = mock(MemberService.class);
        when(service.require(member.getId())).thenReturn(member);
        return new RecordAnalysisService(service, foods, exercises, weights,
                Clock.fixed(Instant.parse("2026-10-31T00:00:00Z"), ZoneOffset.UTC));
    }

    private void food(Member member, LocalDate date, int calories, String carb, String protein, String fat) {
        foods.save(new FoodRecord(member, date, MealType.LUNCH, "기록", BigDecimal.ONE,
                calories, new BigDecimal(carb), new BigDecimal(protein), new BigDecimal(fat)));
    }

    private void exercise(Member member, LocalDate date, int minutes, int calories) {
        exercises.save(new ExerciseRecord(member, date, "운동", minutes, calories));
    }
}
