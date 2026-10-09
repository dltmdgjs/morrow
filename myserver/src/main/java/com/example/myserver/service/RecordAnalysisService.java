package com.example.myserver.service;

import com.example.myserver.domain.member.Member;
import com.example.myserver.dto.ai.AiHealthContext;
import com.example.myserver.dto.chat.tool.RecordAnalysisToolResult;
import com.example.myserver.dto.chat.tool.RecordAnalysisToolResult.Day;
import com.example.myserver.dto.chat.tool.RecordAnalysisToolResult.Totals;
import com.example.myserver.repository.ExerciseRecordRepository;
import com.example.myserver.repository.FoodRecordRepository;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Predicate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Full SQL aggregates for a server-selected calendar period, with at most 31 dated points. */
@Service
public class RecordAnalysisService {
    private static final int MAX_DAYS = 31;
    private final MemberService members;
    private final FoodRecordRepository foods;
    private final ExerciseRecordRepository exercises;
    private final Clock clock;

    public RecordAnalysisService(MemberService members, FoodRecordRepository foods,
            ExerciseRecordRepository exercises, Clock clock) {
        this.members = members;
        this.foods = foods;
        this.exercises = exercises;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public RecordAnalysisToolResult get(Long memberId, LocalDate startDate, LocalDate endDate) {
        if (memberId == null || memberId <= 0) throw new IllegalArgumentException("회원 식별자가 올바르지 않습니다.");
        if (startDate == null || endDate == null || endDate.isBefore(startDate))
            throw new IllegalArgumentException("올바른 기록 분석 기간이 필요합니다.");
        LocalDate today = LocalDate.ofInstant(clock.instant(), ZoneId.of("Asia/Seoul"));
        if (endDate.isAfter(today)) throw new IllegalArgumentException("미래 날짜는 분석할 수 없습니다.");
        long totalDays = ChronoUnit.DAYS.between(startDate, endDate) + 1;
        if (totalDays > MAX_DAYS) throw new IllegalArgumentException("기록 분석 기간은 최대 31일입니다.");
        Member member = members.require(memberId);
        var foodRows = index(foods.aggregateAnalysisDays(memberId, startDate, endDate),
                FoodRecordRepository.RecordAnalysisDailyTotals::getDate, startDate, endDate);
        var exerciseRows = index(exercises.aggregateAnalysisDays(memberId, startDate, endDate),
                ExerciseRecordRepository.RecordAnalysisDailyTotals::getDate, startDate, endDate);
        List<Day> days = new ArrayList<>((int) totalDays);
        for (LocalDate date = startDate; !date.isAfter(endDate); date = date.plusDays(1)) {
            var food = foodRows.get(date);
            var exercise = exerciseRows.get(date);
            long foodCount = food == null ? 0 : positiveCount(food.getRecordCount());
            long exerciseCount = exercise == null ? 0 : positiveCount(exercise.getRecordCount());
            // SQL SUM ignores nulls; COUNT(value) prevents partial sums from appearing complete.
            days.add(new Day(date, foodCount, exerciseCount,
                    food == null ? null : complete(food.getCalories(), food.getCaloriesCount(), foodCount),
                    food == null ? null : complete(food.getCarbohydrate(), food.getCarbohydrateCount(), foodCount),
                    food == null ? null : complete(food.getProtein(), food.getProteinCount(), foodCount),
                    food == null ? null : complete(food.getFat(), food.getFatCount(), foodCount),
                    exercise == null ? null : complete(exercise.getMinutes(), exercise.getMinutesCount(), exerciseCount),
                    exercise == null ? null : complete(exercise.getCaloriesBurned(), exercise.getCaloriesBurnedCount(), exerciseCount)));
        }
        Predicate<Day> foodRecorded = day -> day.foodRecordCount() > 0;
        Predicate<Day> exerciseRecorded = day -> day.exerciseRecordCount() > 0;
        var totals = new Totals(
                count(days, Day::foodRecordCount), count(days, Day::exerciseRecordCount),
                sumLong(days, foodRecorded, Day::consumedCalories),
                sumDecimal(days, foodRecorded, Day::carbohydrate),
                sumDecimal(days, foodRecorded, Day::protein),
                sumDecimal(days, foodRecorded, Day::fat),
                sumLong(days, exerciseRecorded, Day::exerciseMinutes),
                sumLong(days, exerciseRecorded, Day::burnedCalories),
                (int) days.stream().filter(foodRecorded).count(),
                (int) days.stream().filter(exerciseRecorded).count());
        return new RecordAnalysisToolResult(startDate, endDate, (int) totalDays, profile(member), days, totals);
    }

    private static AiHealthContext.ProfileContext profile(Member member) {
        boolean completed = member.isProfileCompleted();
        BigDecimal goalWeight = member.getGoalWeight();
        Integer calorieGoal = member.getDailyCalorieGoal();
        return new AiHealthContext.ProfileContext(completed,
                completed ? member.getGender() : null, completed ? member.getAge() : null,
                completed ? member.getHeight() : null, null,
                completed && goalWeight != null && goalWeight.signum() > 0 ? goalWeight : null,
                completed && calorieGoal != null && calorieGoal > 0 ? calorieGoal : null,
                completed ? member.getActivityLevel() : null);
    }

    private static <T> Map<LocalDate, T> index(List<T> rows, Function<T, LocalDate> dateOf,
            LocalDate start, LocalDate end) {
        Map<LocalDate, T> result = new HashMap<>();
        for (T row : rows) {
            LocalDate date = row == null ? null : dateOf.apply(row);
            if (date == null || date.isBefore(start) || date.isAfter(end) || result.putIfAbsent(date, row) != null)
                throw new IllegalStateException("기록 집계 결과의 날짜가 올바르지 않습니다.");
        }
        return result;
    }

    private static long positiveCount(long count) {
        if (count <= 0) throw new IllegalStateException("기록 집계 결과의 건수가 올바르지 않습니다.");
        return count;
    }

    private static <T> T complete(T sum, long presentCount, long recordCount) {
        if (presentCount < 0 || presentCount > recordCount)
            throw new IllegalStateException("기록 집계 결과의 측정 건수가 올바르지 않습니다.");
        return presentCount == recordCount ? sum : null;
    }

    private static long count(List<Day> days, Function<Day, Long> value) {
        long result = 0;
        for (Day day : days) result = Math.addExact(result, value.apply(day));
        return result;
    }

    private static Long sumLong(List<Day> days, Predicate<Day> recorded, Function<Day, Long> value) {
        Long result = null;
        for (Day day : days) if (recorded.test(day)) {
            Long measurement = value.apply(day);
            if (measurement == null) return null;
            result = result == null ? measurement : Math.addExact(result, measurement);
        }
        return result;
    }

    private static BigDecimal sumDecimal(List<Day> days, Predicate<Day> recorded,
            Function<Day, BigDecimal> value) {
        BigDecimal result = null;
        for (Day day : days) if (recorded.test(day)) {
            BigDecimal measurement = value.apply(day);
            if (measurement == null) return null;
            result = result == null ? measurement : result.add(measurement);
        }
        return result;
    }
}
