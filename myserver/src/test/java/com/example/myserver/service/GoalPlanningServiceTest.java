package com.example.myserver.service;

import com.example.myserver.domain.member.ActivityLevel;
import com.example.myserver.domain.member.Gender;
import com.example.myserver.dto.member.GoalPreviewRequest;
import com.example.myserver.dto.member.GoalPreviewResponse;
import com.example.myserver.dto.member.GoalPreviewResponse.Mode;
import com.example.myserver.dto.member.GoalPreviewResponse.PeriodStatus;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class GoalPlanningServiceTest {
    private final GoalPlanningService service = new GoalPlanningService();

    @Test void lossUsesMifflinActivityProductDeficitAndFinalCalorieRounding() {
        GoalPreviewResponse result = service.calculate(input(Gender.MALE, 30, "175", "70", "65", ActivityLevel.MODERATE));
        assertThat(result.eligible()).isTrue();
        assertThat(result.mode()).isEqualTo(Mode.LOSE);
        assertThat(result.maintenanceCalories()).isEqualTo(2556);
        assertThat(result.dailyCalorieGoal()).isEqualTo(2260);
        assertThat(result.dailyCarbohydrateGoalGrams()).isEqualByComparingTo("282.5");
        assertThat(result.dailyProteinGoalGrams()).isEqualByComparingTo("113.0");
        assertThat(result.dailyFatGoalGrams()).isEqualByComparingTo("75.3");
        assertThat(result.estimatedWeeksMin()).isEqualTo(19);
        assertThat(result.estimatedWeeksMax()).isGreaterThanOrEqualTo(19).isLessThanOrEqualTo(104);
        assertThat(result.periodStatus()).isEqualTo(PeriodStatus.ESTIMATED);
    }

    @Test void femaleConstantAndFifteenPercentDeficitAreApplied() {
        GoalPreviewResponse result = service.calculate(input(Gender.FEMALE, 30, "165", "65", "63", ActivityLevel.SEDENTARY));
        // (650 + 1031.25 - 150 - 161) * 1.2 = 1644.3; 85% = 1397.655.
        assertThat(result.maintenanceCalories()).isEqualTo(1644);
        assertThat(result.dailyCalorieGoal()).isEqualTo(1400);
        assertThat(result.periodStatus()).isEqualTo(PeriodStatus.ESTIMATED);
    }

    @Test void gainUsesTenPercentWith250CalorieCap() {
        GoalPreviewResponse low = service.calculate(input(Gender.FEMALE, 30, "165", "60", "62", ActivityLevel.SEDENTARY));
        assertThat(low.dailyCalorieGoal()).isEqualTo(1740); // 1584.3 * 1.1
        GoalPreviewResponse high = service.calculate(input(Gender.MALE, 30, "175", "70", "75", ActivityLevel.MODERATE));
        assertThat(high.mode()).isEqualTo(Mode.GAIN);
        assertThat(high.dailyCalorieGoal()).isEqualTo(2810);
        assertThat(high.periodStatus()).isEqualTo(PeriodStatus.ESTIMATED);
        assertThat(high.estimatedWeeksMax()).isGreaterThanOrEqualTo(high.estimatedWeeksMin());
    }

    @Test void maintenanceUsesStrictQuarterKilogramThresholdAndHasNoDuration() {
        GoalPreviewResponse maintain = service.calculate(input(Gender.MALE, 30, "175", "70", "70.249", ActivityLevel.MODERATE));
        assertThat(maintain.mode()).isEqualTo(Mode.MAINTAIN);
        assertThat(maintain.dailyCalorieGoal()).isEqualTo(2560);
        assertThat(maintain.periodStatus()).isEqualTo(PeriodStatus.MAINTAIN);
        assertThat(maintain.estimatedWeeksMin()).isNull();
        assertThat(maintain.estimatedWeeksMax()).isNull();
        assertThat(service.calculate(input(Gender.MALE, 30, "175", "70", "70.25", ActivityLevel.MODERATE)).mode()).isEqualTo(Mode.GAIN);
        assertThat(service.calculate(input(Gender.MALE, 30, "175", "70", "69.75", ActivityLevel.MODERATE)).mode()).isEqualTo(Mode.LOSE);
    }

    @Test void allActivityFactorsAreDeterministic() {
        int[] maintenance = {1979, 2267, 2556, 2844, 3133};
        for (int i = 0; i < ActivityLevel.values().length; i++) {
            assertThat(service.calculate(input(Gender.MALE, 30, "175", "70", "70", ActivityLevel.values()[i])).maintenanceCalories())
                    .isEqualTo(maintenance[i]);
        }
    }

    @Test void lossFloorUsesActualFinalDeficitForPeriod() {
        GoalPreviewResponse result = service.calculate(input(Gender.FEMALE, 60, "155", "55", "54", ActivityLevel.SEDENTARY));
        // Maintenance 1269.3, floor1200 => actual daily deficit69.3, not requested15%.
        assertThat(result.eligible()).isTrue();
        assertThat(result.dailyCalorieGoal()).isEqualTo(1200);
        assertThat(result.estimatedWeeksMin()).isEqualTo(16);
        assertThat(result.notes()).anyMatch(note -> note.contains("하한"));
    }

    @Test void lowMaintenanceIsNotAutomaticallyRecommendedEvenForMaintenanceOrGain() {
        for (String goal : new String[]{"44", "45", "46"}) {
            assertIneligible(service.calculate(input(Gender.FEMALE, 78, "150", "45", goal, ActivityLevel.SEDENTARY)), "ENERGY_RANGE_UNSUPPORTED");
        }
    }

    @Test void floorThatErasesDeficitIsNotPresentedAsLossPlan() {
        // Male REE1250 *1.2=1500; floor1500 would erase the deficit.
        assertIneligible(service.calculate(input(Gender.MALE, 51, "160", "50", "49", ActivityLevel.SEDENTARY)), "ENERGY_RANGE_UNSUPPORTED");
    }

    @Test void extremeMeasurementsCannotProduceOutOfScopeAutomaticCalorieGoals() {
        assertIneligible(service.calculate(input(Gender.FEMALE, 78, "100", "30", "30", ActivityLevel.SEDENTARY)), "ENERGY_RANGE_UNSUPPORTED");
        assertIneligible(service.calculate(input(Gender.MALE, 30, "250", "300", "290", ActivityLevel.VERY_ACTIVE)), "ENERGY_RANGE_UNSUPPORTED");
        assertIneligible(service.calculate(input(Gender.MALE, 30, "250", "300", "300", ActivityLevel.VERY_ACTIVE)), "ENERGY_RANGE_UNSUPPORTED");
    }

    @Test void longOrEquilibriumLimitedScenarioKeepsCalorieGoalButSuppressesDuration() {
        GoalPreviewResponse result = service.calculate(input(Gender.MALE, 30, "180", "100", "80", ActivityLevel.MODERATE));
        assertThat(result.eligible()).isTrue();
        assertThat(result.dailyCalorieGoal()).isEqualTo(2770);
        assertThat(result.periodStatus()).isEqualTo(PeriodStatus.REVIEW_REQUIRED);
        assertThat(result.reasonCode()).isEqualTo("PERIOD_REVIEW_REQUIRED");
        assertThat(result.estimatedWeeksMin()).isNull();
        assertThat(result.estimatedWeeksMax()).isNull();
        assertThat(result.message()).doesNotContain("불가능");
    }

    @Test void tinyButValidChangeDoesNotPlateauFromIntermediateRounding() {
        GoalPreviewResponse result = service.calculate(input(Gender.FEMALE, 30, "165", "65", "64.75", ActivityLevel.SEDENTARY));
        assertThat(result.periodStatus()).isEqualTo(PeriodStatus.ESTIMATED);
        assertThat(result.estimatedWeeksMin()).isEqualTo(2);
        assertThat(result.estimatedWeeksMax()).isEqualTo(2);
    }

    @Test void unsupportedAgeAndGenderReturnNoNumericEstimates() {
        for (int age : new int[]{17, 79}) assertIneligible(service.calculate(input(Gender.MALE, age, "175", "70", "65", ActivityLevel.MODERATE)), "AGE_OUT_OF_SCOPE");
        assertIneligible(service.calculate(input(Gender.OTHER, 30, "175", "70", "65", ActivityLevel.MODERATE)), "GENDER_NOT_SUPPORTED");
        assertThat(service.calculate(input(Gender.MALE, 18, "175", "70", "65", ActivityLevel.MODERATE)).eligible()).isTrue();
        assertThat(service.calculate(input(Gender.MALE, 78, "175", "70", "65", ActivityLevel.MODERATE)).eligible()).isTrue();
    }

    @Test void professionalGuidanceAndUnansweredConfirmationPreventAutomaticPlan() {
        GoalPreviewRequest base = input(Gender.MALE, 30, "175", "70", "65", ActivityLevel.MODERATE);
        assertIneligible(service.calculate(new GoalPreviewRequest(base.gender(), base.age(), base.height(), base.currentWeight(), base.goalWeight(), base.activityLevel(), true)), "PROFESSIONAL_GUIDANCE_REQUIRED");
        assertIneligible(service.calculate(new GoalPreviewRequest(base.gender(), base.age(), base.height(), base.currentWeight(), base.goalWeight(), base.activityLevel(), null)), "MISSING_INPUT");
    }

    @Test void measurementRangeAndBothBmiInputsAreProductEligibilityGates() {
        assertIneligible(service.calculate(input(Gender.MALE, 30, "99.99", "70", "65", ActivityLevel.MODERATE)), "MEASUREMENT_OUT_OF_SCOPE");
        assertIneligible(service.calculate(input(Gender.MALE, 30, "250.01", "70", "65", ActivityLevel.MODERATE)), "MEASUREMENT_OUT_OF_SCOPE");
        assertIneligible(service.calculate(input(Gender.MALE, 30, "175", "29.99", "65", ActivityLevel.MODERATE)), "MEASUREMENT_OUT_OF_SCOPE");
        assertIneligible(service.calculate(input(Gender.MALE, 30, "175", "70", "300.01", ActivityLevel.MODERATE)), "MEASUREMENT_OUT_OF_SCOPE");
        assertIneligible(service.calculate(input(Gender.MALE, 30, "175", "50", "60", ActivityLevel.MODERATE)), "BMI_OUT_OF_SCOPE");
        assertIneligible(service.calculate(input(Gender.MALE, 30, "175", "70", "50", ActivityLevel.MODERATE)), "BMI_OUT_OF_SCOPE");
    }

    @Test void gainTargetAtBmi30IsExcludedButLossFromHigherBmiRemainsInScope() {
        assertIneligible(service.calculate(input(Gender.MALE, 30, "180", "90", "97.2", ActivityLevel.MODERATE)), "GAIN_TARGET_OUT_OF_SCOPE");
        assertThat(service.calculate(input(Gender.MALE, 30, "180", "100", "97.2", ActivityLevel.MODERATE)).eligible()).isTrue();
    }

    @Test void macroRoundingIsOneDecimalAndRepresentsPlannedCaloriesWithinOneKcal() {
        GoalPreviewResponse result = service.calculate(input(Gender.MALE, 30, "175", "70", "65", ActivityLevel.MODERATE));
        BigDecimal representedCalories = result.dailyCarbohydrateGoalGrams().multiply(new BigDecimal("4"))
                .add(result.dailyProteinGoalGrams().multiply(new BigDecimal("4")))
                .add(result.dailyFatGoalGrams().multiply(new BigDecimal("9")));
        assertThat(representedCalories.subtract(BigDecimal.valueOf(result.dailyCalorieGoal())).abs()).isLessThanOrEqualTo(BigDecimal.ONE);
        assertThat(result.dailyFatGoalGrams().scale()).isEqualTo(1);
        assertThat(result.notes()).anyMatch(note -> note.contains("범위를 벗어날"));
    }

    private static GoalPreviewRequest input(Gender gender, int age, String height, String weight, String goal, ActivityLevel activity) {
        return new GoalPreviewRequest(gender, age, new BigDecimal(height), new BigDecimal(weight), new BigDecimal(goal), activity, false);
    }

    private static void assertIneligible(GoalPreviewResponse result, String reasonCode) {
        assertThat(result.eligible()).isFalse();
        assertThat(result.reasonCode()).isEqualTo(reasonCode);
        assertThat(result.periodStatus()).isEqualTo(PeriodStatus.NOT_ELIGIBLE);
        assertThat(result.mode()).isNull();
        assertThat(result.dailyCalorieGoal()).isNull();
        assertThat(result.dailyCarbohydrateGoalGrams()).isNull();
        assertThat(result.dailyProteinGoalGrams()).isNull();
        assertThat(result.dailyFatGoalGrams()).isNull();
        assertThat(result.maintenanceCalories()).isNull();
        assertThat(result.estimatedWeeksMin()).isNull();
        assertThat(result.estimatedWeeksMax()).isNull();
    }
}
