package com.example.myserver.service.mission;

import com.example.myserver.domain.member.ActivityLevel;
import com.example.myserver.domain.member.Gender;
import com.example.myserver.dto.ai.AiHealthContext;
import com.example.myserver.dto.health.HealthSummaryResponse;
import com.example.myserver.dto.health.WeightTrend;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** Package-private, identity-free fixture for policy and coordinator unit tests. */
final class MissionPolicyFixtures {
    static final LocalDate TODAY = LocalDate.of(2026, 10, 9);
    private MissionPolicyFixtures() {}
    static Snapshot snapshot() { return new Snapshot(); }
    static BigDecimal bd(String value) { return new BigDecimal(value); }

    static final class Snapshot {
        boolean completed = true;
        Integer age = 30;
        Gender gender = Gender.MALE;
        ActivityLevel activity = ActivityLevel.MODERATE;
        Integer calorieGoal = 2000;
        BigDecimal goalWeight = bd("70");
        int foodDays;
        int exerciseDays;
        long exerciseMinutes;
        BigDecimal averageExerciseMinutes;
        BigDecimal protein;
        BigDecimal carbohydrate;
        BigDecimal fat;
        int snackDays;
        List<AiHealthContext.ExerciseTypeSummary> exerciseTypes = List.of();
        List<AiHealthContext.DailyHealthSnapshot> daily = List.of(missingDay(TODAY));

        Snapshot noProfile() { completed = false; age = null; activity = null; calorieGoal = null; goalWeight = null; return this; }
        Snapshot age(Integer value) { age = value; return this; }
        Snapshot activity(ActivityLevel value) { activity = value; return this; }
        Snapshot gender(Gender value) { gender = value; return this; }
        Snapshot goalWeight(String value) { goalWeight = value == null ? null : bd(value); return this; }
        Snapshot calorieGoal(Integer value) { calorieGoal = value; return this; }
        Snapshot food(int days, String protein, String carbohydrate, String fat) {
            foodDays = days;
            this.protein = protein == null ? null : bd(protein);
            this.carbohydrate = carbohydrate == null ? null : bd(carbohydrate);
            this.fat = fat == null ? null : bd(fat);
            return this;
        }
        Snapshot exercise(int days, long minutes, String average, String name, long count, long typeMinutes) {
            exerciseDays = days; exerciseMinutes = minutes;
            averageExerciseMinutes = average == null ? null : bd(average);
            exerciseTypes = name == null ? List.of() : List.of(new AiHealthContext.ExerciseTypeSummary(name, count, typeMinutes, 200));
            return this;
        }
        Snapshot snackDays(int days) { snackDays = days; return this; }
        Snapshot todayExercise(Long minutes, boolean recorded) {
            daily = List.of(new AiHealthContext.DailyHealthSnapshot(TODAY, null, null, null, null, null,
                    minutes, null, false, false, recorded));
            return this;
        }
        Snapshot datedWeight(String weight, LocalDate date, boolean recorded) {
            daily = List.of(new AiHealthContext.DailyHealthSnapshot(date, weight == null ? null : bd(weight),
                    null, null, null, null, null, null, false, recorded, false), missingDay(TODAY));
            return this;
        }
        AiHealthContext build() {
            var profile = new AiHealthContext.ProfileContext(completed, gender, age, bd("175"), null,
                    goalWeight, calorieGoal, activity);
            return new AiHealthContext(profile, summary(TODAY.minusDays(6), TODAY, foodDays, exerciseDays,
                    exerciseMinutes, averageExerciseMinutes, protein, carbohydrate, fat, calorieGoal),
                    summary(TODAY.minusDays(13), TODAY.minusDays(7), 0, 0, 0, null, null, null, null, calorieGoal),
                    new AiHealthContext.PeriodComparison(null, null, null, 0, 0, 0), daily,
                    new AiHealthContext.MealPattern(0, foodDays, foodDays, snackDays, List.of()),
                    new AiHealthContext.ExercisePattern(exerciseTypes));
        }
    }
    private static AiHealthContext.DailyHealthSnapshot missingDay(LocalDate date) {
        return new AiHealthContext.DailyHealthSnapshot(date, null, null, null, null, null, null, null, false, false, false);
    }
    private static HealthSummaryResponse summary(LocalDate start, LocalDate end, int foodDays, int exerciseDays,
            long exerciseMinutes, BigDecimal averageMinutes, BigDecimal protein, BigDecimal carbohydrate,
            BigDecimal fat, Integer calorieGoal) {
        return new HealthSummaryResponse(new HealthSummaryResponse.Period(start, end, 7),
                new HealthSummaryResponse.WeightSummary(null, null, null, null, null, WeightTrend.INSUFFICIENT_DATA),
                new HealthSummaryResponse.NutritionSummary(null, foodDays == 0 ? null : bd("1800"), calorieGoal,
                        null, carbohydrate, protein, fat),
                new HealthSummaryResponse.ExerciseSummary(exerciseDays, exerciseDays, exerciseMinutes, averageMinutes, 0),
                new HealthSummaryResponse.RecordSummary(foodDays, 0, exerciseDays, bd("0"), bd("0")));
    }
}
