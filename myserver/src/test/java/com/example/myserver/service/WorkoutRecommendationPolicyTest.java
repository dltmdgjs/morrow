package com.example.myserver.service;

import com.example.myserver.domain.exercise.ExerciseCategory;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import static org.assertj.core.api.Assertions.assertThat;

/** Public catalog names only. No profile, database, provider or exercise records are accessed. */
class WorkoutRecommendationPolicyTest {
    @ParameterizedTest
    @CsvSource({"걷기,walking", "천천히 걷기,walking", "빠른 걷기,walking", "트레드밀 걷기,walking",
            "걷기 운동,walking", "출퇴근 걷기,walking", "실내 자전거,cycling", "자전거,cycling",
            "산악 자전거,cycling", "스피닝,cycling", "러닝,running", "가벼운 러닝,running",
            "트레드밀 러닝,running", "인터벌 러닝,running", "조깅,running", "마라톤,running",
            "트레킹,hiking", "등산,hiking", "하이킹,hiking", "웨이트 트레이닝,general_strength",
            "근력 운동 일반,general_strength", "고강도 근력 운동,general_strength", "웨이트 머신 운동,general_strength",
            "스트레칭,stretching", "가벼운 스트레칭,stretching"})
    void knownCatalogVariantsShareTheirMovementFamily(String name, String family) {
        assertThat(WorkoutRecommendationPolicy.movementFamily(name)).isEqualTo(family);
    }

    @Test void distinctSpecificMovementsDoNotCollapseJustBecauseTheyShareACategory() {
        assertThat(List.of("걷기", "스쿼트 운동", "팔굽혀펴기", "플랭크", "스트레칭", "요가", "필라테스")
                .stream().map(WorkoutRecommendationPolicy::movementFamily).toList()).doesNotHaveDuplicates();
        assertThat(WorkoutRecommendationPolicy.movementFamily("스쿼트 운동")).isEqualTo("name:스쿼트운동");
        assertThat(WorkoutRecommendationPolicy.movementFamily("플랭크")).isEqualTo("name:플랭크");
    }

    @Test void normalizationHandlesWhitespaceAndCompatibilityCharactersWithoutSubstringGuessing() {
        assertThat(WorkoutRecommendationPolicy.movementFamily("  빠른   걷기  ")).isEqualTo("walking");
        assertThat(WorkoutRecommendationPolicy.movementFamily("실내\t자전거")).isEqualTo("cycling");
        assertThat(WorkoutRecommendationPolicy.movementFamily("Ｚｕｍｂａ")).isEqualTo("name:zumba");
        assertThat(WorkoutRecommendationPolicy.movementFamily("  합성 새로운 운동 ")).isEqualTo("name:합성새로운운동");
        assertThat(WorkoutRecommendationPolicy.movementFamily("걷기와 요리 합성 운동")).isEqualTo("name:걷기와요리합성운동");
        assertThat(WorkoutRecommendationPolicy.movementFamily("스쿼트 운동 변형")).isEqualTo("name:스쿼트운동변형");
    }

    @ParameterizedTest
    @CsvSource({"걷기,CARDIO,CARDIO", "천천히 걷기,OTHER,CARDIO", "실내 자전거,DAILY_ACTIVITY,CARDIO",
            "러닝,OTHER,CARDIO", "등산,SPORTS,CARDIO", "수영,SPORTS,CARDIO", "계단 오르기,DAILY_ACTIVITY,CARDIO",
            "근력 운동 일반,OTHER,STRENGTH", "스쿼트 운동,STRENGTH,STRENGTH",
            "플랭크,FLEXIBILITY,STRENGTH", "plank,OTHER,STRENGTH",
            "스트레칭,OTHER,MOBILITY", "요가,FLEXIBILITY,MOBILITY", "필라테스,FLEXIBILITY,STRENGTH",
            "줌바,DANCE,CARDIO", "합성 새로운 운동,SPORTS,OTHER", "합성 유산소 운동,CARDIO,CARDIO",
            "합성 근력 운동,STRENGTH,STRENGTH", "명상,FLEXIBILITY,OTHER", "재활 운동,FLEXIBILITY,OTHER"})
    void knownActivitiesAndCatalogCategoriesSupplyOnlyTheFourProposalRoles(
            String name, ExerciseCategory category, String expected) {
        assertThat(WorkoutRecommendationPolicy.workoutRole(name, category).name()).isEqualTo(expected);
    }

    @Test void otherRoleNeverInventsAMovementOrTreatsAnUnknownNameAsARecognizedAlias() {
        assertThat(WorkoutRecommendationPolicy.workoutRole("  합성 새로운 운동 ", ExerciseCategory.OTHER))
                .isEqualTo(WorkoutRecommendationPolicy.WorkoutRole.OTHER);
        assertThat(WorkoutRecommendationPolicy.movementFamily("  합성 새로운 운동 ")).isEqualTo("name:합성새로운운동");
        assertThat(WorkoutRecommendationPolicy.workoutRole("걷기와 요리 합성 운동", ExerciseCategory.OTHER))
                .isEqualTo(WorkoutRecommendationPolicy.WorkoutRole.OTHER);
        assertThat(WorkoutRecommendationPolicy.workoutRole("  플랭크  ", ExerciseCategory.FLEXIBILITY))
                .isEqualTo(WorkoutRecommendationPolicy.WorkoutRole.STRENGTH);
        assertThat(WorkoutRecommendationPolicy.workoutRole("필라테스", null))
                .isEqualTo(WorkoutRecommendationPolicy.WorkoutRole.STRENGTH);
        assertThat(WorkoutRecommendationPolicy.workoutRole("팔굽혀펴기", null))
                .isEqualTo(WorkoutRecommendationPolicy.WorkoutRole.STRENGTH);
        assertThat(WorkoutRecommendationPolicy.workoutRole("스쿼트 운동", null))
                .isEqualTo(WorkoutRecommendationPolicy.WorkoutRole.STRENGTH);
    }
}
