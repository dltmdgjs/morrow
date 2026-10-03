package com.example.myserver;

import com.example.myserver.domain.exercise.ExerciseRecord;
import com.example.myserver.domain.exercise.ExerciseCategory;
import com.example.myserver.domain.exercise.ExerciseInputType;
import com.example.myserver.domain.exercise.ExerciseMaster;
import com.example.myserver.domain.food.FoodRecord;
import com.example.myserver.domain.food.MealType;
import com.example.myserver.domain.member.ActivityLevel;
import com.example.myserver.domain.member.Gender;
import com.example.myserver.domain.member.Member;
import com.example.myserver.domain.weight.WeightRecord;
import com.example.myserver.repository.ExerciseRecordRepository;
import com.example.myserver.repository.ExerciseMasterRepository;
import com.example.myserver.repository.FoodRecordRepository;
import com.example.myserver.repository.MemberRepository;
import com.example.myserver.repository.WeightRecordRepository;
import com.example.myserver.service.AiHealthContextService;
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

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@Transactional
@Import(AiHealthContextIntegrationTest.FixedClockConfiguration.class)
class AiHealthContextIntegrationTest {
    private static final LocalDate CURRENT_START = LocalDate.of(2026, 8, 6);
    private static final LocalDate CURRENT_END = LocalDate.of(2026, 8, 12);

    @Autowired AiHealthContextService contexts;
    @Autowired MemberRepository members;
    @Autowired WeightRecordRepository weights;
    @Autowired FoodRecordRepository foods;
    @Autowired ExerciseRecordRepository exercises;
    @Autowired ExerciseMasterRepository exerciseMasters;
    @Autowired EntityManager entityManager;
    @Autowired EntityManagerFactory entityManagerFactory;

    private Statistics statistics;

    @AfterEach
    void disableStatistics() {
        if (statistics != null) {
            statistics.setStatisticsEnabled(false);
        }
    }

    @Test
    void createsIsolatedContextWithExactlyFourSelects() {
        Member target = members.save(completedMember("target-context@example.com"));
        Member other = members.save(completedMember("other-context@example.com"));

        weights.save(new WeightRecord(target, CURRENT_END, new BigDecimal("68.2")));
        foods.save(new FoodRecord(
                target,
                CURRENT_START,
                MealType.BREAKFAST,
                "대상 음식",
                BigDecimal.ONE,
                500,
                new BigDecimal("50"),
                new BigDecimal("30"),
                new BigDecimal("10")));
        ExerciseMaster targetMaster = exerciseMasters.save(new ExerciseMaster(
                9_001L,
                "대상 운동",
                "대상운동",
                ExerciseCategory.CARDIO,
                new BigDecimal("8.5"),
                ExerciseInputType.DURATION,
                true));
        exercises.save(new ExerciseRecord(
                target,
                CURRENT_END,
                targetMaster,
                30,
                new BigDecimal("8.5"),
                new BigDecimal("68.2"),
                200));

        weights.save(new WeightRecord(other, CURRENT_END, new BigDecimal("99.9")));
        foods.save(new FoodRecord(
                other,
                CURRENT_START,
                MealType.DINNER,
                "다른 회원 음식",
                BigDecimal.ONE,
                999,
                BigDecimal.ONE,
                BigDecimal.ONE,
                BigDecimal.ONE));
        exercises.save(new ExerciseRecord(other, CURRENT_END, "다른 회원 운동", 99, 999));

        entityManager.flush();
        entityManager.clear();
        statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        statistics.setStatisticsEnabled(true);
        statistics.clear();

        var context = contexts.create(target.getId());

        assertThat(statistics.getPrepareStatementCount()).isEqualTo(4);
        assertThat(context.profile().currentPeriodLatestWeight()).isEqualByComparingTo("68.2");
        assertThat(context.dailyTrend()).filteredOn(snapshot -> snapshot.foodRecorded())
                .singleElement()
                .satisfies(snapshot -> assertThat(snapshot.calories()).isEqualTo(500L));
        assertThat(context.mealPattern().frequentFoods())
                .extracting(food -> food.foodName())
                .containsExactly("대상 음식")
                .doesNotContain("다른 회원 음식");
        assertThat(context.exercisePattern().exerciseTypes())
                .extracting(exercise -> exercise.exerciseName())
                .containsExactly("대상 운동")
                .doesNotContain("다른 회원 운동");
    }

    private static Member completedMember(String email) {
        return new Member(
                email,
                "encoded",
                "컨텍스트 회원",
                Gender.FEMALE,
                30,
                new BigDecimal("165"),
                new BigDecimal("65"),
                2000,
                ActivityLevel.MODERATE);
    }

    @TestConfiguration
    static class FixedClockConfiguration {
        @Bean
        @Primary
        Clock fixedAiHealthContextClock() {
            return Clock.fixed(
                    Instant.parse("2026-08-12T03:00:00Z"),
                    ZoneId.of("Asia/Seoul"));
        }
    }
}
