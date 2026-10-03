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
import com.fasterxml.jackson.databind.JsonNode;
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
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@Transactional
@Import(AiHealthDataToolQueryBudgetIntegrationTest.FixedClockConfiguration.class)
class AiHealthDataToolQueryBudgetIntegrationTest {
    private static final LocalDate TODAY = LocalDate.of(2026, 8, 23);
    private static final int RAW_RECORD_COUNT = 201;
    private static final int MAX_SERIALIZED_TOOL_RESULT_BYTES = 100_000;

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
    void toolsStayMemberScopedBoundedAndWithinFixedSelectBudgets() throws Exception {
        Member target = members.save(member("query-budget-target@example.com"));
        Member other = members.save(member("query-budget-other@example.com"));
        Member withoutWeight = members.save(member("query-budget-no-weight@example.com"));

        weights.saveAll(List.of(
                new WeightRecord(target, TODAY.minusDays(1), decimal("71.20")),
                new WeightRecord(target, TODAY, decimal("70.40")),
                new WeightRecord(other, TODAY, decimal("99.90"))));

        List<FoodRecord> targetFoods = new ArrayList<>();
        List<ExerciseRecord> targetExercises = new ArrayList<>();
        for (int index = 0; index < RAW_RECORD_COUNT; index++) {
            targetFoods.add(food(target, "target-food-" + index, 1));
            targetExercises.add(exercise(target, "target-exercise-" + index, 1, 2));
        }
        foods.saveAll(targetFoods);
        exercises.saveAll(targetExercises);
        foods.save(food(other, "OTHER_MEMBER_SECRET", 9_999));
        exercises.save(exercise(other, "OTHER_MEMBER_SECRET", 999, 9_999));

        Long targetId = target.getId();
        Long otherId = other.getId();
        Long withoutWeightId = withoutWeight.getId();
        flushClearAndEnableStatistics();

        var weightResult = tools.getWeightHistory(
                targetId, range(TODAY.minusDays(1), TODAY));
        assertSelectCount(1);
        assertThat(weightResult.recordCount()).isEqualTo(2);
        assertThat(weightResult.records()).extracting(record -> record.weight())
                .containsExactly(decimal("71.20"), decimal("70.40"))
                .doesNotContain(decimal("99.90"));
        assertSafeBoundedJson(weightResult);

        resetPersistenceContextAndStatistics();
        var foodResult = tools.getFoodRecords(targetId, range(TODAY, TODAY));
        assertSelectCount(2);
        assertThat(statistics.getEntityLoadCount()).isLessThanOrEqualTo(200);
        assertThat(foodResult.recordCount()).isEqualTo(RAW_RECORD_COUNT);
        assertThat(foodResult.returnedCount()).isEqualTo(200);
        assertThat(foodResult.truncated()).isTrue();
        assertThat(foodResult.records()).hasSize(200)
                .extracting(record -> record.foodName())
                .doesNotContain("OTHER_MEMBER_SECRET");
        assertSafeBoundedJson(foodResult);

        resetPersistenceContextAndStatistics();
        var exerciseResult = tools.getExerciseRecords(targetId, range(TODAY, TODAY));
        assertSelectCount(2);
        assertThat(statistics.getEntityLoadCount()).isLessThanOrEqualTo(200);
        assertThat(exerciseResult.recordCount()).isEqualTo(RAW_RECORD_COUNT);
        assertThat(exerciseResult.returnedCount()).isEqualTo(200);
        assertThat(exerciseResult.truncated()).isTrue();
        assertThat(exerciseResult.records()).hasSize(200)
                .extracting(record -> record.exerciseName())
                .doesNotContain("OTHER_MEMBER_SECRET");
        assertSafeBoundedJson(exerciseResult);

        resetPersistenceContextAndStatistics();
        var dailyResult = tools.getDailyRecord(
                targetId, new AiChatToolDateRequest(TODAY.toString()));
        assertSelectCount(5);
        assertThat(dailyResult.nutrition().totalCalories()).isEqualTo(RAW_RECORD_COUNT);
        assertThat(dailyResult.exercise().totalCaloriesBurned())
                .isEqualTo(RAW_RECORD_COUNT * 2);
        assertThat(dailyResult.exercise().totalDurationMinutes())
                .isEqualTo(RAW_RECORD_COUNT);
        assertThat(dailyResult.foodRecordCount()).isEqualTo(RAW_RECORD_COUNT);
        assertThat(dailyResult.foodReturnedCount()).isEqualTo(200);
        assertThat(dailyResult.foodTruncated()).isTrue();
        assertThat(dailyResult.foods()).hasSize(200);
        assertThat(dailyResult.exerciseRecordCount()).isEqualTo(RAW_RECORD_COUNT);
        assertThat(dailyResult.exerciseReturnedCount()).isEqualTo(200);
        assertThat(dailyResult.exerciseTruncated()).isTrue();
        assertThat(dailyResult.exercises()).hasSize(200);
        assertSafeBoundedJson(dailyResult);

        resetPersistenceContextAndStatistics();
        var summaryResult = tools.getHealthSummary(targetId, range(TODAY, TODAY));
        assertSelectCount(4);
        assertThat(summaryResult.nutrition().averageCaloriesPerRecordedDay())
                .isEqualByComparingTo(Integer.toString(RAW_RECORD_COUNT));
        assertThat(summaryResult.exercise().totalExerciseCount())
                .isEqualTo(RAW_RECORD_COUNT);
        assertSafeBoundedJson(summaryResult);

        resetPersistenceContextAndStatistics();
        var emptyDaily = tools.getDailyRecord(
                withoutWeightId, new AiChatToolDateRequest(TODAY.toString()));
        assertSelectCount(4);
        assertThat(emptyDaily.weight()).isNull();
        assertThat(emptyDaily.foodRecordCount()).isZero();
        assertThat(emptyDaily.exerciseRecordCount()).isZero();

        resetPersistenceContextAndStatistics();
        var otherDaily = tools.getDailyRecord(
                otherId, new AiChatToolDateRequest(TODAY.toString()));
        assertSelectCount(5);
        assertThat(otherDaily.foods()).singleElement()
                .extracting(record -> record.foodName())
                .isEqualTo("OTHER_MEMBER_SECRET");
        assertThat(otherDaily.exercises()).singleElement()
                .extracting(record -> record.exerciseName())
                .isEqualTo("OTHER_MEMBER_SECRET");
    }

    private void assertSafeBoundedJson(Object result) throws Exception {
        byte[] json = objectMapper.writeValueAsBytes(result);
        assertThat(json.length).isLessThan(MAX_SERIALIZED_TOOL_RESULT_BYTES);
        assertThat(new String(json, StandardCharsets.UTF_8))
                .doesNotContain("OTHER_MEMBER_SECRET");

        Set<String> fieldNames = new HashSet<>();
        collectFieldNames(objectMapper.readTree(json), fieldNames);
        assertThat(fieldNames).doesNotContain(
                "id",
                "member",
                "memberId",
                "foodMaster",
                "foodMasterId",
                "exerciseMaster",
                "exerciseMasterId",
                "met",
                "metSnapshot",
                "bodyWeight",
                "bodyWeightUsed");
    }

    private static void collectFieldNames(JsonNode node, Set<String> fieldNames) {
        if (node.isObject()) {
            node.fields().forEachRemaining(entry -> {
                fieldNames.add(entry.getKey());
                collectFieldNames(entry.getValue(), fieldNames);
            });
        } else if (node.isArray()) {
            node.forEach(child -> collectFieldNames(child, fieldNames));
        }
    }

    private void flushClearAndEnableStatistics() {
        entityManager.flush();
        entityManager.clear();
        statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        statistics.setStatisticsEnabled(true);
        statistics.clear();
    }

    private void resetPersistenceContextAndStatistics() {
        entityManager.clear();
        statistics.clear();
    }

    private void assertSelectCount(long expected) {
        assertThat(statistics.getPrepareStatementCount()).isEqualTo(expected);
    }

    private static AiChatToolDateRangeRequest range(LocalDate start, LocalDate end) {
        return new AiChatToolDateRangeRequest(start.toString(), end.toString());
    }

    private static Member member(String email) {
        return new Member(
                email,
                "encoded",
                "Query budget member",
                Gender.OTHER,
                30,
                decimal("170"),
                decimal("65"),
                2_000,
                ActivityLevel.MODERATE);
    }

    private static FoodRecord food(
            Member member, String name, int calories) {
        return new FoodRecord(
                member,
                TODAY,
                MealType.LUNCH,
                name,
                BigDecimal.ONE,
                calories,
                BigDecimal.ONE,
                BigDecimal.ONE,
                BigDecimal.ONE);
    }

    private static ExerciseRecord exercise(
            Member member, String name, int duration, int calories) {
        return new ExerciseRecord(member, TODAY, name, duration, calories);
    }

    private static BigDecimal decimal(String value) {
        return new BigDecimal(value);
    }

    @TestConfiguration
    static class FixedClockConfiguration {
        @Bean
        @Primary
        Clock fixedAiHealthDataToolClockForQueryBudget() {
            return Clock.fixed(
                    Instant.parse("2026-08-23T03:00:00Z"),
                    ZoneId.of("Asia/Seoul"));
        }
    }
}
