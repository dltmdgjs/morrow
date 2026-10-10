package com.example.myserver.service.mission;

import com.example.myserver.domain.member.ActivityLevel;
import com.example.myserver.domain.member.Gender;
import com.example.myserver.domain.mission.MissionActionCategory;
import com.example.myserver.domain.mission.MissionKind;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;
import static com.example.myserver.service.mission.MissionPolicyFixtures.*;
import static org.assertj.core.api.Assertions.*;

class PersonalizedMissionPolicyTest {
    private final PersonalizedMissionPolicy policy = new PersonalizedMissionPolicy();

    @Test void profileOnlyCreatesTwoBasicAndTwoGenuineProfilePersonalActions() {
        var context = policy.create(snapshot().build(), TODAY, List.of());
        var actions = policy.defaults(context);
        assertThat(actions).hasSize(4);
        assertThat(actions.stream().filter(action -> action.kind() == MissionKind.BASIC)).hasSize(2);
        assertThat(actions.stream().filter(action -> action.kind() == MissionKind.PERSONAL)).hasSize(2);
        assertThat(actions).extracting(MissionActionCandidate::actionCode)
                .contains("WATER_GLASS", "SCREEN_BREAK_BEFORE_BED", "COMFORTABLE_WALK", "BALANCED_MEAL");
        assertThat(action(context, "COMFORTABLE_WALK").reason()).contains("설정한 활동량", "운동 기록이 없어");
        assertThat(action(context, "BALANCED_MEAL").reason()).contains("2000kcal", "식사 전체를 알 수 없어");
    }

    @Test void noProfileAndNoRecordsCreateExactlyThreeBasicActions() {
        var context = policy.create(snapshot().noProfile().build(), TODAY, List.of());
        assertThat(context.personalCount()).isZero();
        assertThat(context.eligibleActions()).isEmpty();
        assertThat(policy.defaults(context)).hasSize(3).allMatch(action -> action.kind() == MissionKind.BASIC);
        assertThat(policy.defaults(context)).isEqualTo(policy.basicOnly());
    }

    @Test void richMemberRecordsPermitFiveActionsWithoutCategoryMonoculture() {
        var context = rich();
        var actions = policy.defaults(context);
        assertThat(context.personalCount()).isEqualTo(3);
        assertThat(actions).hasSize(5);
        assertThat(actions.stream().filter(action -> action.kind() == MissionKind.PERSONAL))
                .extracting(MissionActionCandidate::category).contains(MissionActionCategory.ACTIVITY, MissionActionCategory.NUTRITION);
        assertThat(actions).extracting(MissionActionCandidate::actionCode).doesNotHaveDuplicates();
    }

    @Test void proteinReasonComparesRecordedDaysAgainstExistingAppGoalNotAClinicalDeficiency() {
        var context = policy.create(snapshot().food(4, "40", "180", "80").build(), TODAY, List.of());
        var protein = action(context, "PROTEIN_WITH_MEAL");
        assertThat(protein.reason()).contains("최근 4일", "40g", "100g", "앱의 계획 목표", "미기록 식사는 포함하지 않았습니다");
        assertThat(protein.targetValue()).isEqualByComparingTo(BigDecimal.ONE);
        assertThat(protein.targetUnit()).isEqualTo("끼");
        assertThat(protein.reason()).doesNotContain("결핍", "부족증", "질환");
    }

    @Test void weightGoalReasonDistinguishesLossGainAndMaintenanceUsingDatedWeight() {
        for (String goal : List.of("65", "75", "70")) {
            var latest = new MissionActionPlanningContext.WeightFact(bd("70"), TODAY.minusDays(10));
            var context = policy.create(snapshot().goalWeight(goal).build(), TODAY, List.of(), latest);
            String reason = action(context, "BALANCED_MEAL").reason();
            assertThat(reason).contains(TODAY.minusDays(10).toString(), "체중 70kg", "목표 " + goal + "kg");
            assertThat(reason).contains(goal.equals("65") ? "식사 제한 대신" : goal.equals("75") ? "빠뜨리지 않는" : "유지하기 좋은");
        }
    }

    @Test void latestWeightIsDerivedOnlyFromDatedRecordedWeightNotUnrecordedValues() {
        var unrecorded = policy.create(snapshot().datedWeight("0", TODAY.minusDays(2), false).build(), TODAY, List.of());
        assertThat(unrecorded.latestKnownWeight()).isNull();
        assertThat(action(unrecorded, "BALANCED_MEAL").reason()).doesNotContain("0kg");
        var recorded = policy.create(snapshot().datedWeight("80", TODAY.minusDays(2), true).build(), TODAY, List.of());
        assertThat(recorded.latestKnownWeight().date()).isEqualTo(TODAY.minusDays(2));
        assertThat(action(recorded, "BALANCED_MEAL").reason()).contains("체중 80kg");
    }

    @Test void repeatedRecentRunningMayBeSuggestedOnlyForKnownAdultNonSedentaryProfile() {
        var eligible = policy.create(snapshot().exercise(2, 60, "30", "러닝", 2, 60).build(), TODAY, List.of());
        assertThat(eligible.eligibleActions()).extracting(MissionActionCandidate::actionCode).contains("EASY_RUN").doesNotContain("COMFORTABLE_WALK");
        assertThat(action(eligible, "EASY_RUN").targetValue()).isBetween(bd("5"), bd("15"));
        var once = policy.create(snapshot().exercise(2, 60, "30", "러닝", 1, 60).build(), TODAY, List.of());
        assertThat(once.eligibleActions()).extracting(MissionActionCandidate::actionCode).contains("COMFORTABLE_WALK").doesNotContain("EASY_RUN");
        var sedentary = policy.create(snapshot().activity(ActivityLevel.SEDENTARY).exercise(2, 60, "30", "러닝", 2, 60).build(), TODAY, List.of());
        assertThat(sedentary.eligibleActions()).extracting(MissionActionCandidate::actionCode).doesNotContain("EASY_RUN");
    }

    @Test void age65UnknownAgeAndMinorStayWithWalkingEvenWithRepeatedRunningRecords() {
        for (Integer age : new Integer[]{65, null, 17}) {
            var context = policy.create(snapshot().age(age).exercise(3, 120, "40", "running", 3, 120).build(), TODAY, List.of());
            assertThat(context.eligibleActions()).extracting(MissionActionCandidate::actionCode).contains("COMFORTABLE_WALK").doesNotContain("EASY_RUN");
            if (age != null) assertThat(action(context, "COMFORTABLE_WALK").targetValue()).isLessThanOrEqualTo(bd("10"));
        }
    }

    @Test void treadmillWalkingAndMixedLabelsAreNotEvidenceOfRunningExperience() {
        for (String name : List.of("러닝머신 걷기", "running machine walking", "러닝 후 스트레칭", "달리기와 걷기")) {
            var context = policy.create(snapshot().exercise(3, 90, "30", name, 3, 90).build(), TODAY, List.of());
            assertThat(context.eligibleActions()).extracting(MissionActionCandidate::actionCode)
                    .contains("COMFORTABLE_WALK").doesNotContain("EASY_RUN");
        }
    }

    @Test void twoRunningEntriesOnOneRecordedDayAreNotARepeatedDayRoutine() {
        var context = policy.create(snapshot().exercise(1, 60, "60", "러닝", 2, 60).build(), TODAY, List.of());
        assertThat(context.eligibleActions()).extracting(MissionActionCandidate::actionCode).doesNotContain("EASY_RUN");
    }

    @Test void fatCompositionDoesNotInventHowTheRecordedFoodsWereCooked() {
        var context = policy.create(snapshot().food(3, "40", "120", "90").build(), TODAY, List.of());
        assertThat(action(context, "STEAMED_OR_GRILLED_MEAL").reason())
                .contains("실제 조리법은 알 수 없어").doesNotContain("기록에 나타난 조리 선택");
    }

    @Test void todaysRecorded30MinutesSelectRecoveryInsteadOfAdditionalActivity() {
        var context = policy.create(snapshot().exercise(2, 80, "40", "running", 2, 80).todayExercise(30L, true).build(), TODAY, List.of());
        assertThat(context.eligibleActions()).extracting(MissionActionCandidate::actionCode)
                .contains("POST_ACTIVITY_STRETCH").doesNotContain("EASY_RUN", "COMFORTABLE_WALK");
        assertThat(action(context, "POST_ACTIVITY_STRETCH").reason()).contains("오늘 저장한 운동 시간은 30분", "추가 운동량보다");
        assertThat(action(context, "POST_ACTIVITY_STRETCH").category()).isEqualTo(MissionActionCategory.RECOVERY);
    }

    @Test void missingIntakeAndUnrecordedExerciseAreUnknownRatherThanZeroActualBehavior() {
        var sparse = policy.create(snapshot().noProfile().food(0, "0", "0", "0").todayExercise(60L, false).build(), TODAY, List.of());
        assertThat(sparse.eligibleActions()).isEmpty();
        assertThat(policy.defaults(sparse)).allMatch(action -> action.kind() == MissionKind.BASIC);
        var configured = policy.create(snapshot().food(0, "0", "0", "0").todayExercise(null, false).build(), TODAY, List.of());
        assertThat(configured.eligibleActions()).extracting(MissionActionCandidate::actionCode).doesNotContain("PROTEIN_WITH_MEAL", "POST_ACTIVITY_STRETCH");
        assertThat(action(configured, "BALANCED_MEAL").reason()).contains("식사 전체를 알 수 없어");
    }

    @Test void recentActionIsDemotedWithoutPermanentlyBanningUsefulHabits() {
        var plain = rich();
        var recent = policy.create(plain.health(), TODAY, List.of("PROTEIN_WITH_MEAL"));
        assertThat(recent.eligibleActions().get(recent.eligibleActions().size() - 1).actionCode()).isEqualTo("PROTEIN_WITH_MEAL");
        assertThat(policy.defaults(recent)).extracting(MissionActionCandidate::actionCode).doesNotContain("PROTEIN_WITH_MEAL");
        var onlyChoicesRecent = policy.create(snapshot().build(), TODAY, List.of("COMFORTABLE_WALK", "BALANCED_MEAL"));
        assertThat(policy.defaults(onlyChoicesRecent)).hasSize(4);
    }

    @Test void rejectsUnsupportedDuplicatesWrongCountNullAndMissingCategoryDiversity() {
        var context = rich();
        for (List<String> invalid : List.of(List.of("UNKNOWN", "PROTEIN_WITH_MEAL", "BALANCED_MEAL"),
                List.of("COMFORTABLE_WALK", "COMFORTABLE_WALK", "PROTEIN_WITH_MEAL"),
                List.of("COMFORTABLE_WALK"),
                List.of("PROTEIN_WITH_MEAL", "BALANCED_MEAL", "FRUIT_SNACK"))) {
            assertThatThrownBy(() -> policy.resolve(context, invalid)).isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> policy.resolve(context, null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void resolvedActionsAreExactlyServerAuthoredValuesAndConcreteNonRecordingTargets() {
        var context = rich();
        var actions = policy.resolve(context, List.of("COMFORTABLE_WALK", "PROTEIN_WITH_MEAL", "BALANCED_MEAL"));
        assertThat(actions).hasSize(5).allSatisfy(action -> {
            assertThat(action.title()).doesNotContain("기록", "입력", "저장");
            assertThat(action.description()).doesNotContain("기록하기", "입력하기", "저장하기");
            assertThat(action.targetValue()).isPositive().isLessThanOrEqualTo(bd("30"));
            assertThat(action.targetUnit()).isIn("잔", "분", "끼", "번", "가지");
            assertThat(action.title().length()).isLessThanOrEqualTo(80);
            assertThat(action.description().length()).isLessThanOrEqualTo(300);
            assertThat(action.reason().length()).isLessThanOrEqualTo(300);
        });
        assertThat(actions.stream().filter(action -> action.kind() == MissionKind.PERSONAL).toList())
                .containsExactly(action(context, "COMFORTABLE_WALK"), action(context, "PROTEIN_WITH_MEAL"), action(context, "BALANCED_MEAL"));
    }

    @Test void genderAloneDoesNotChangeTheActivityCodeOrDose() {
        var male = policy.create(snapshot().gender(Gender.MALE).exercise(2, 80, "40", "러닝", 2, 80).build(), TODAY, List.of());
        var female = policy.create(snapshot().gender(Gender.FEMALE).exercise(2, 80, "40", "러닝", 2, 80).build(), TODAY, List.of());
        assertThat(action(male, "EASY_RUN")).isEqualTo(action(female, "EASY_RUN"));
    }

    @Test void invalidOrDifferentDateSnapshotFailsInsteadOfInventingPersonalization() {
        assertThatThrownBy(() -> policy.create(null, TODAY, List.of())).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> policy.create(snapshot().build(), TODAY.plusDays(1), List.of())).isInstanceOf(IllegalStateException.class);
    }

    private MissionActionPlanningContext rich() {
        return policy.create(snapshot().food(4, "40", "180", "80").snackDays(3)
                .exercise(3, 90, "30", "걷기", 3, 90).datedWeight("80", TODAY.minusDays(2), true).build(), TODAY, List.of());
    }
    private MissionActionCandidate action(MissionActionPlanningContext context, String code) {
        return context.eligibleActions().stream().filter(action -> action.actionCode().equals(code)).findFirst().orElseThrow();
    }
}
