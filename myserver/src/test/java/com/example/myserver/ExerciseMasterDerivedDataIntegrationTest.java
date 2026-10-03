package com.example.myserver;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.myserver.domain.exercise.ExerciseCategory;
import com.example.myserver.domain.exercise.ExerciseInputType;
import com.example.myserver.domain.exercise.ExerciseMaster;
import com.example.myserver.domain.member.ActivityLevel;
import com.example.myserver.domain.member.Gender;
import com.example.myserver.dto.exercise.ExerciseMasterRecordRequest;
import com.example.myserver.dto.exercise.ExerciseRecordRequest;
import com.example.myserver.dto.member.MemberRequest;
import com.example.myserver.dto.weight.WeightRecordRequest;
import com.example.myserver.repository.ExerciseMasterRepository;
import com.example.myserver.service.DailyRecordService;
import com.example.myserver.service.ExerciseRecordService;
import com.example.myserver.service.HealthSummaryService;
import com.example.myserver.service.MemberService;
import com.example.myserver.service.StatisticsService;
import com.example.myserver.service.WeightRecordService;
import java.math.BigDecimal;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@Transactional
class ExerciseMasterDerivedDataIntegrationTest {
    private static final LocalDate DATE = LocalDate.of(2026, 8, 12);

    @Autowired ExerciseMasterRepository masters;
    @Autowired ExerciseRecordService exercises;
    @Autowired MemberService members;
    @Autowired WeightRecordService weights;
    @Autowired DailyRecordService dailyRecords;
    @Autowired StatisticsService statistics;
    @Autowired HealthSummaryService healthSummaries;

    @Test
    void legacyAndCatalogRecordsAreBothIncludedWithoutChangingDerivedApiContracts() {
        Long memberId = members.create(new MemberRequest(
                "exercise-derived@example.com",
                "password",
                "집계회원",
                Gender.MALE,
                30,
                new BigDecimal("175"),
                new BigDecimal("70"),
                2000,
                ActivityLevel.MODERATE)).id();
        weights.save(memberId, new WeightRecordRequest(DATE, new BigDecimal("70")));
        ExerciseMaster master = masters.save(new ExerciseMaster(
                3_001L,
                "실내 자전거",
                "실내자전거",
                ExerciseCategory.CARDIO,
                new BigDecimal("4.0"),
                ExerciseInputType.DURATION,
                true));

        exercises.create(memberId, new ExerciseRecordRequest(DATE, "직접 입력 운동", 10, 100));
        exercises.createFromMaster(
                memberId, new ExerciseMasterRecordRequest(DATE, master.getId(), 30));

        var daily = dailyRecords.get(memberId, DATE);
        var stats = statistics.get(memberId, DATE, DATE);
        var summary = healthSummaries.get(memberId, DATE, DATE);

        assertThat(daily.exercises()).hasSize(2);
        assertThat(daily.exerciseSummary().totalDuration()).isEqualTo(40);
        assertThat(daily.exerciseSummary().totalCaloriesBurned()).isEqualTo(247);
        assertThat(stats.dailyCaloriesBurned()).singleElement().satisfies(point ->
                assertThat(point.value()).isEqualTo(247));
        assertThat(summary.exercise().exerciseDays()).isEqualTo(1);
        assertThat(summary.exercise().totalExerciseCount()).isEqualTo(2);
        assertThat(summary.exercise().totalMinutes()).isEqualTo(40);
        assertThat(summary.exercise().totalCaloriesBurned()).isEqualTo(247);
    }
}
