package com.example.myserver.service;

import com.example.myserver.domain.exercise.ExerciseRecord;
import com.example.myserver.domain.food.FoodRecord;
import com.example.myserver.domain.member.Member;
import com.example.myserver.domain.weight.WeightRecord;
import com.example.myserver.dto.health.HealthSummaryResponse;
import com.example.myserver.dto.health.WeightTrend;
import com.example.myserver.repository.ExerciseRecordRepository;
import com.example.myserver.repository.FoodRecordRepository;
import com.example.myserver.repository.WeightRecordRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;

@Service
public class HealthSummaryService {
    private static final BigDecimal STABLE_WEIGHT_THRESHOLD_KG = new BigDecimal("0.20");
    private static final int AVERAGE_SCALE = 1;
    private static final int RATE_SCALE = 1;
    private static final int WEIGHT_SCALE = 2;

    private final MemberService members;
    private final WeightRecordRepository weights;
    private final FoodRecordRepository foods;
    private final ExerciseRecordRepository exercises;

    public HealthSummaryService(
            MemberService members,
            WeightRecordRepository weights,
            FoodRecordRepository foods,
            ExerciseRecordRepository exercises) {
        this.members = members;
        this.weights = weights;
        this.foods = foods;
        this.exercises = exercises;
    }

    @Transactional(readOnly = true)
    public HealthSummaryResponse get(Long memberId, LocalDate startDate, LocalDate endDate) {
        WeightRecordService.checkRange(startDate, endDate);

        Member member = members.require(memberId);
        List<WeightRecord> weightRecords =
                weights.findByMemberIdAndDateBetweenOrderByDateAsc(memberId, startDate, endDate);
        List<FoodRecord> foodRecords =
                foods.findByMemberIdAndDateBetweenOrderByDateAscIdAsc(memberId, startDate, endDate);
        List<ExerciseRecord> exerciseRecords =
                exercises.findByMemberIdAndDateBetweenOrderByDateAscIdAsc(memberId, startDate, endDate);

        return summarize(member, startDate, endDate, weightRecords, foodRecords, exerciseRecords);
    }

    HealthSummaryResponse summarize(
            Member member,
            LocalDate startDate,
            LocalDate endDate,
            List<WeightRecord> weightRecords,
            List<FoodRecord> foodRecords,
            List<ExerciseRecord> exerciseRecords) {
        WeightRecordService.checkRange(startDate, endDate);

        long totalDays = ChronoUnit.DAYS.between(startDate, endDate) + 1;
        int foodRecordedDays = distinctFoodDays(foodRecords);
        int weightRecordedDays = distinctWeightDays(weightRecords);
        int exerciseRecordedDays =
                (int) exerciseRecords.stream().map(ExerciseRecord::getDate).distinct().count();

        return new HealthSummaryResponse(
                new HealthSummaryResponse.Period(startDate, endDate, totalDays),
                weightSummary(member, weightRecords),
                nutritionSummary(member, foodRecords, totalDays, foodRecordedDays),
                exerciseSummary(exerciseRecords, exerciseRecordedDays),
                new HealthSummaryResponse.RecordSummary(
                        foodRecordedDays,
                        weightRecordedDays,
                        exerciseRecordedDays,
                        completionRate(foodRecordedDays, totalDays),
                        completionRate(weightRecordedDays, totalDays)));
    }

    private HealthSummaryResponse.WeightSummary weightSummary(
            Member member, List<WeightRecord> records) {
        BigDecimal goalWeight = validGoalWeight(member);
        if (records.isEmpty()) {
            return new HealthSummaryResponse.WeightSummary(
                    null, null, null, goalWeight, null, WeightTrend.INSUFFICIENT_DATA);
        }

        BigDecimal startWeight = records.get(0).getWeight();
        BigDecimal latestWeight = records.get(records.size() - 1).getWeight();
        BigDecimal differenceFromGoal = goalWeight == null
                ? null
                : scaleWeight(latestWeight.subtract(goalWeight));

        if (records.size() == 1) {
            return new HealthSummaryResponse.WeightSummary(
                    startWeight,
                    latestWeight,
                    null,
                    goalWeight,
                    differenceFromGoal,
                    WeightTrend.INSUFFICIENT_DATA);
        }

        BigDecimal rawChange = latestWeight.subtract(startWeight);
        return new HealthSummaryResponse.WeightSummary(
                startWeight,
                latestWeight,
                scaleWeight(rawChange),
                goalWeight,
                differenceFromGoal,
                trend(rawChange));
    }

    private HealthSummaryResponse.NutritionSummary nutritionSummary(
            Member member,
            List<FoodRecord> records,
            long totalDays,
            int foodRecordedDays) {
        Integer dailyCalorieGoal = validDailyCalorieGoal(member);
        if (foodRecordedDays == 0) {
            return new HealthSummaryResponse.NutritionSummary(
                    null, null, dailyCalorieGoal, null, null, null, null);
        }

        long totalCalories = records.stream().mapToLong(FoodRecord::getCalories).sum();
        BigDecimal totalCarbohydrate = records.stream()
                .map(FoodRecord::getCarbohydrate)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal totalProtein = records.stream()
                .map(FoodRecord::getProtein)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal totalFat = records.stream()
                .map(FoodRecord::getFat)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        BigDecimal averageCaloriesPerPeriodDay = average(BigDecimal.valueOf(totalCalories), totalDays);
        BigDecimal averageCaloriesPerRecordedDay = average(
                BigDecimal.valueOf(totalCalories), foodRecordedDays);
        BigDecimal averageCalorieDifference = dailyCalorieGoal == null
                ? null
                : averageCaloriesPerRecordedDay
                        .subtract(BigDecimal.valueOf(dailyCalorieGoal))
                        .setScale(AVERAGE_SCALE, RoundingMode.HALF_UP);

        return new HealthSummaryResponse.NutritionSummary(
                averageCaloriesPerPeriodDay,
                averageCaloriesPerRecordedDay,
                dailyCalorieGoal,
                averageCalorieDifference,
                average(totalCarbohydrate, foodRecordedDays),
                average(totalProtein, foodRecordedDays),
                average(totalFat, foodRecordedDays));
    }

    private HealthSummaryResponse.ExerciseSummary exerciseSummary(
            List<ExerciseRecord> records,
            int exerciseDays) {
        long totalMinutes = records.stream().mapToLong(ExerciseRecord::getDuration).sum();
        long totalCaloriesBurned = records.stream()
                .mapToLong(ExerciseRecord::getCaloriesBurned)
                .sum();
        BigDecimal averageMinutes = exerciseDays == 0
                ? null
                : average(BigDecimal.valueOf(totalMinutes), exerciseDays);

        return new HealthSummaryResponse.ExerciseSummary(
                exerciseDays,
                records.size(),
                totalMinutes,
                averageMinutes,
                totalCaloriesBurned);
    }

    private static int distinctFoodDays(List<FoodRecord> records) {
        return (int) records.stream().map(FoodRecord::getDate).distinct().count();
    }

    private static int distinctWeightDays(List<WeightRecord> records) {
        return (int) records.stream().map(WeightRecord::getDate).distinct().count();
    }

    private static BigDecimal average(BigDecimal total, long divisor) {
        return total.divide(BigDecimal.valueOf(divisor), AVERAGE_SCALE, RoundingMode.HALF_UP);
    }

    private static BigDecimal completionRate(int recordedDays, long totalDays) {
        return BigDecimal.valueOf(recordedDays)
                .multiply(BigDecimal.valueOf(100))
                .divide(BigDecimal.valueOf(totalDays), RATE_SCALE, RoundingMode.HALF_UP);
    }

    private static BigDecimal scaleWeight(BigDecimal value) {
        return value.setScale(WEIGHT_SCALE, RoundingMode.HALF_UP);
    }

    private static BigDecimal validGoalWeight(Member member) {
        BigDecimal value = member.getGoalWeight();
        return member.isProfileCompleted() && value != null && value.signum() > 0 ? value : null;
    }

    private static Integer validDailyCalorieGoal(Member member) {
        Integer value = member.getDailyCalorieGoal();
        return member.isProfileCompleted() && value != null && value > 0 ? value : null;
    }

    private static WeightTrend trend(BigDecimal change) {
        if (change.abs().compareTo(STABLE_WEIGHT_THRESHOLD_KG) < 0) {
            return WeightTrend.STABLE;
        }
        return change.signum() > 0 ? WeightTrend.UP : WeightTrend.DOWN;
    }
}
