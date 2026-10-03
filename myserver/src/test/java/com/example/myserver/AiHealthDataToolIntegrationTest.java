package com.example.myserver;

import com.example.myserver.domain.exercise.ExerciseRecord;
import com.example.myserver.domain.food.FoodRecord;
import com.example.myserver.domain.food.MealType;
import com.example.myserver.domain.member.ActivityLevel;
import com.example.myserver.domain.member.Gender;
import com.example.myserver.domain.member.Member;
import com.example.myserver.domain.weight.WeightRecord;
import com.example.myserver.dto.chat.tool.AiChatToolDateRangeRequest;
import com.example.myserver.dto.chat.tool.AiChatToolDateRequest;
import com.example.myserver.repository.ExerciseRecordRepository;
import com.example.myserver.repository.FoodRecordRepository;
import com.example.myserver.repository.MemberRepository;
import com.example.myserver.repository.WeightRecordRepository;
import com.example.myserver.service.AiHealthDataToolService;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@Transactional
@Import(AiHealthDataToolIntegrationTest.FixedClockConfiguration.class)
class AiHealthDataToolIntegrationTest {
    private static final LocalDate TODAY = LocalDate.of(2026, 8, 23);

    @Autowired AiHealthDataToolService tools;
    @Autowired MemberRepository members;
    @Autowired WeightRecordRepository weights;
    @Autowired FoodRecordRepository foods;
    @Autowired ExerciseRecordRepository exercises;
    @Autowired EntityManager entityManager;
    @Autowired EntityManagerFactory entityManagerFactory;
    @Autowired ObjectMapper objectMapper;

    private Statistics statistics;

    @AfterEach
    void disableStatistics() {
        if (statistics != null) statistics.setStatisticsEnabled(false);
    }

    @Test
    void rawToolsAreMemberScopedInclusiveAndStayWithinQueryBudgets() {
        LocalDate start = TODAY.minusDays(2);
        Member target = members.save(member("target-tool@example.com"));
        Member other = members.save(member("other-tool@example.com"));

        weights.saveAll(List.of(
                new WeightRecord(target, start, decimal("72.0")),
                new WeightRecord(target, TODAY, decimal("70.0")),
                new WeightRecord(other, TODAY, decimal("99.9"))));
        foods.saveAll(List.of(
                food(target, start, "target-start", 100),
                food(target, TODAY, "target-end", 200),
                food(other, TODAY, "other-food", 999)));
        exercises.saveAll(List.of(
                exercise(target, start, "target-start", 10, 50),
                exercise(target, TODAY, "target-end", 20, 100),
                exercise(other, TODAY, "other-exercise", 99, 999)));
        Long targetId = target.getId();
        flushAndClear();

        enableAndClearStatistics();
        var weightResult = tools.getWeightHistory(targetId, range(start, TODAY));
        assertThat(statistics.getPrepareStatementCount()).isEqualTo(1);
        assertThat(weightResult.records()).extracting(record -> record.date())
                .containsExactly(start, TODAY);
        assertThat(weightResult.records()).extracting(record -> record.weight())
                .containsExactly(decimal("72.00"), decimal("70.00"));

        statistics.clear();
        var foodResult = tools.getFoodRecords(targetId, range(start, TODAY));
        assertThat(statistics.getPrepareStatementCount()).isEqualTo(2);
        assertThat(foodResult.recordCount()).isEqualTo(2);
        assertThat(foodResult.records()).extracting(record -> record.foodName())
                .containsExactly("target-start", "target-end")
                .doesNotContain("other-food");

        statistics.clear();
        var exerciseResult = tools.getExerciseRecords(targetId, range(start, TODAY));
        assertThat(statistics.getPrepareStatementCount()).isEqualTo(2);
        assertThat(exerciseResult.recordCount()).isEqualTo(2);
        assertThat(exerciseResult.records()).extracting(record -> record.exerciseName())
                .containsExactly("target-start", "target-end")
                .doesNotContain("other-exercise");

        statistics.clear();
        var summary = tools.getHealthSummary(targetId, range(start, TODAY));
        assertThat(statistics.getPrepareStatementCount()).isEqualTo(4);
        assertThat(summary.weight().latestWeight()).isEqualByComparingTo("70.0");
        assertThat(summary.nutrition().averageCaloriesPerRecordedDay())
                .isEqualByComparingTo("150.0");
        assertThat(summary.exercise().totalCaloriesBurned()).isEqualTo(150);
    }

    @Test
    void rawAndDailyPayloadsCapAtTwoHundredAndDoNotSerializeInternalFields()
            throws Exception {
        Member target = members.save(member("capped-tool@example.com"));
        List<FoodRecord> foodRecords = new ArrayList<>();
        List<ExerciseRecord> exerciseRecords = new ArrayList<>();
        for (int index = 0; index < 201; index++) {
            foodRecords.add(food(target, TODAY, "food-" + index, 1));
            exerciseRecords.add(exercise(
                    target, TODAY, "exercise-" + index, 1, 2));
        }
        foods.saveAll(foodRecords);
        exercises.saveAll(exerciseRecords);
        Long targetId = target.getId();
        flushAndClear();

        enableAndClearStatistics();
        var foodResult = tools.getFoodRecords(targetId, range(TODAY, TODAY));
        assertThat(statistics.getPrepareStatementCount()).isEqualTo(2);
        assertThat(statistics.getEntityLoadCount()).isLessThanOrEqualTo(200);
        assertThat(foodResult.recordCount()).isEqualTo(201);
        assertThat(foodResult.returnedCount()).isEqualTo(200);
        assertThat(foodResult.truncated()).isTrue();
        assertThat(foodResult.records()).hasSize(200);

        entityManager.clear();
        statistics.clear();
        var exerciseResult = tools.getExerciseRecords(targetId, range(TODAY, TODAY));
        assertThat(statistics.getPrepareStatementCount()).isEqualTo(2);
        assertThat(statistics.getEntityLoadCount()).isLessThanOrEqualTo(200);
        assertThat(exerciseResult.recordCount()).isEqualTo(201);
        assertThat(exerciseResult.returnedCount()).isEqualTo(200);
        assertThat(exerciseResult.truncated()).isTrue();
        assertThat(exerciseResult.records()).hasSize(200);

        entityManager.clear();
        statistics.clear();
        var dailyResult = tools.getDailyRecord(
                targetId, new AiChatToolDateRequest(TODAY.toString()));
        assertThat(dailyResult.nutrition().totalCalories()).isEqualTo(201);
        assertThat(dailyResult.exercise().totalCaloriesBurned()).isEqualTo(402);
        assertThat(dailyResult.foodRecordCount()).isEqualTo(201);
        assertThat(dailyResult.foodReturnedCount()).isEqualTo(200);
        assertThat(dailyResult.foodTruncated()).isTrue();
        assertThat(dailyResult.foods()).hasSize(200);
        assertThat(dailyResult.exerciseRecordCount()).isEqualTo(201);
        assertThat(dailyResult.exerciseReturnedCount()).isEqualTo(200);
        assertThat(dailyResult.exerciseTruncated()).isTrue();
        assertThat(dailyResult.exercises()).hasSize(200);

        String json = objectMapper.writeValueAsString(dailyResult);
        assertThat(json)
                .doesNotContain("\"id\"")
                .doesNotContain("memberId")
                .doesNotContain("foodMaster")
                .doesNotContain("exerciseMaster")
                .doesNotContain("metSnapshot")
                .doesNotContain("bodyWeightUsed");
    }

    private void flushAndClear() {
        entityManager.flush();
        entityManager.clear();
    }

    private void enableAndClearStatistics() {
        statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        statistics.setStatisticsEnabled(true);
        statistics.clear();
    }

    private static AiChatToolDateRangeRequest range(LocalDate start, LocalDate end) {
        return new AiChatToolDateRangeRequest(start.toString(), end.toString());
    }

    private static Member member(String email) {
        return new Member(
                email,
                "encoded",
                "Tool member",
                Gender.FEMALE,
                30,
                decimal("165"),
                decimal("65"),
                2000,
                ActivityLevel.MODERATE);
    }

    private static FoodRecord food(Member member, LocalDate date, String name, int calories) {
        return new FoodRecord(
                member,
                date,
                MealType.LUNCH,
                name,
                BigDecimal.ONE,
                calories,
                BigDecimal.ONE,
                BigDecimal.ONE,
                BigDecimal.ONE);
    }

    private static ExerciseRecord exercise(
            Member member, LocalDate date, String name, int duration, int calories) {
        return new ExerciseRecord(member, date, name, duration, calories);
    }

    private static BigDecimal decimal(String value) {
        return new BigDecimal(value);
    }

    @TestConfiguration
    static class FixedClockConfiguration {
        @Bean
        @Primary
        Clock fixedAiHealthDataToolClock() {
            return Clock.fixed(
                    Instant.parse("2026-08-23T03:00:00Z"),
                    ZoneId.of("Asia/Seoul"));
        }
    }
}
