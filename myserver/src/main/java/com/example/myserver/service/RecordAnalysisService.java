package com.example.myserver.service;

import com.example.myserver.domain.member.Member;
import com.example.myserver.dto.ai.AiHealthContext;
import com.example.myserver.dto.chat.tool.RecordAnalysisToolResult;
import com.example.myserver.dto.chat.tool.RecordAnalysisToolResult.Day;
import com.example.myserver.dto.chat.tool.RecordAnalysisToolResult.Totals;
import com.example.myserver.dto.chat.tool.RecordAnalysisToolResult.AnalysisContext;
import com.example.myserver.dto.chat.tool.RecordAnalysisToolResult.FoodObservation;
import com.example.myserver.dto.chat.tool.RecordAnalysisToolResult.ExerciseObservation;
import com.example.myserver.dto.chat.tool.RecordAnalysisToolResult.MealSummary;
import com.example.myserver.dto.chat.tool.RecordAnalysisToolResult.Comparison;
import com.example.myserver.dto.chat.tool.RecordAnalysisToolResult.WeightContext;
import com.example.myserver.dto.chat.tool.RecordAnalysisToolResult.WeightObservation;
import com.example.myserver.dto.chat.tool.RecordAnalysisToolResult.WeightTrend;
import com.example.myserver.repository.ExerciseRecordRepository;
import com.example.myserver.repository.FoodRecordRepository;
import com.example.myserver.repository.WeightRecordRepository;
import java.math.BigDecimal;
import java.text.Normalizer;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.HashSet;
import java.util.function.Function;
import java.util.function.Predicate;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.transaction.annotation.Transactional;

/** Full SQL aggregates for a server-selected calendar period, with at most 31 dated points. */
@Service
public class RecordAnalysisService {
    private static final int MAX_DAYS = 31;
    private static final int FOOD_EXAMPLES = 40;
    private static final int EXERCISE_EXAMPLES = 20;
    private final MemberService members;
    private final FoodRecordRepository foods;
    private final ExerciseRecordRepository exercises;
    private final Clock clock;
    private final WeightRecordRepository weights;

    /** Aggregate-only constructor retained for older fixtures; production uses the injected form. */
    public RecordAnalysisService(MemberService members, FoodRecordRepository foods,
            ExerciseRecordRepository exercises, Clock clock) {
        this(members, foods, exercises, null, clock);
    }

    @Autowired
    public RecordAnalysisService(MemberService members, FoodRecordRepository foods,
            ExerciseRecordRepository exercises, WeightRecordRepository weights, Clock clock) {
        this.members = members;
        this.foods = foods;
        this.exercises = exercises;
        this.clock = clock;
        this.weights = weights;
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
        final LocalDate previousStart;
        final LocalDate previousEnd;
        try { previousStart = startDate.minusDays(totalDays); previousEnd = startDate.minusDays(1); }
        catch (java.time.DateTimeException invalid) { throw new IllegalArgumentException("비교할 이전 기간이 올바르지 않습니다.", invalid); }
        Member member = members.require(memberId);
        List<Day> days = days(memberId, startDate, endDate, (int) totalDays);
        Totals totals = totals(days);
        List<Day> previous = days(memberId, previousStart, previousEnd, (int) totalDays);
        WeightContext weight = weight(memberId, member, startDate, endDate);
        var foodExamples = foodExamples(memberId, startDate, endDate, totals.foodRecordCount());
        var exerciseExamples = exerciseExamples(memberId, startDate, endDate, totals.exerciseRecordCount());
        AnalysisContext context = new AnalysisContext(foodExamples,
                totals.foodRecordCount(), totals.foodRecordCount() > foodExamples.size(),
                exerciseExamples, totals.exerciseRecordCount(), totals.exerciseRecordCount() > exerciseExamples.size(),
                meals(memberId, startDate, endDate, (int) totalDays),
                new Comparison(previousStart, previousEnd, (int) totalDays, totals(previous)), weight);
        // A failed contextual query must fail this read as a whole, never fabricate absence.
        BigDecimal periodWeight = weight.recordedDate() != null && !weight.recordedDate().isBefore(startDate) ? weight.currentWeight() : null;
        return new RecordAnalysisToolResult(startDate, endDate, (int) totalDays, profile(member, periodWeight), days, totals, context);
    }

    private List<Day> days(Long memberId, LocalDate startDate, LocalDate endDate, int totalDays) {
        var foodRows = index(foods.aggregateAnalysisDays(memberId, startDate, endDate),
                FoodRecordRepository.RecordAnalysisDailyTotals::getDate, startDate, endDate);
        var exerciseRows = index(exercises.aggregateAnalysisDays(memberId, startDate, endDate),
                ExerciseRecordRepository.RecordAnalysisDailyTotals::getDate, startDate, endDate);
        List<Day> days = new ArrayList<>(totalDays);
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
        return List.copyOf(days);
    }

    private static Totals totals(List<Day> days) {
        Predicate<Day> foodRecorded = day -> day.foodRecordCount() > 0;
        Predicate<Day> exerciseRecorded = day -> day.exerciseRecordCount() > 0;
        return new Totals(
                count(days, Day::foodRecordCount), count(days, Day::exerciseRecordCount),
                sumLong(days, foodRecorded, Day::consumedCalories),
                sumDecimal(days, foodRecorded, Day::carbohydrate),
                sumDecimal(days, foodRecorded, Day::protein),
                sumDecimal(days, foodRecorded, Day::fat),
                sumLong(days, exerciseRecorded, Day::exerciseMinutes),
                sumLong(days, exerciseRecorded, Day::burnedCalories),
                (int) days.stream().filter(foodRecorded).count(),
                (int) days.stream().filter(exerciseRecorded).count());
    }

    private static AiHealthContext.ProfileContext profile(Member member, BigDecimal currentWeight) {
        boolean completed = member.isProfileCompleted();
        BigDecimal goalWeight = member.getGoalWeight();
        Integer calorieGoal = member.getDailyCalorieGoal();
        return new AiHealthContext.ProfileContext(completed,
                completed ? member.getGender() : null, completed ? member.getAge() : null,
                completed ? member.getHeight() : null, currentWeight,
                completed && goalWeight != null && goalWeight.signum() > 0 ? goalWeight : null,
                completed && calorieGoal != null && calorieGoal > 0 ? calorieGoal : null,
                completed ? member.getActivityLevel() : null);
    }

    private List<FoodObservation> foodExamples(Long memberId, LocalDate start, LocalDate end, long total) {
        var rows = foods.findDiningObservations(memberId, start, end, PageRequest.of(0, FOOD_EXAMPLES));
        if (rows.size() > FOOD_EXAMPLES || rows.size() > total) throw new IllegalStateException("식사 관찰 건수가 올바르지 않습니다.");
        List<FoodObservation> result = new ArrayList<>(rows.size());
        for (var row : rows) {
            if (row == null || row.getMealType() == null) throw new IllegalStateException("식사 관찰이 올바르지 않습니다.");
            dateInRange(row.getDate(), start, end);
            result.add(new FoodObservation(row.getDate(), row.getMealType().name(), name(row.getFoodName())));
        }
        return result;
    }

    private List<ExerciseObservation> exerciseExamples(Long memberId, LocalDate start, LocalDate end, long total) {
        var rows = exercises.findDiningObservations(memberId, start, end, PageRequest.of(0, EXERCISE_EXAMPLES));
        if (rows.size() > EXERCISE_EXAMPLES || rows.size() > total) throw new IllegalStateException("운동 관찰 건수가 올바르지 않습니다.");
        List<ExerciseObservation> result = new ArrayList<>(rows.size());
        for (var row : rows) {
            if (row == null) throw new IllegalStateException("운동 관찰이 올바르지 않습니다.");
            dateInRange(row.getDate(), start, end);
            nonnegative(row.getDurationMinutes()); nonnegative(row.getCaloriesBurned());
            result.add(new ExerciseObservation(row.getDate(), name(row.getExerciseName()),
                    row.getCategory() == null ? null : row.getCategory().name(), row.getDurationMinutes(), row.getCaloriesBurned()));
        }
        return result;
    }

    private List<MealSummary> meals(Long memberId, LocalDate start, LocalDate end, int days) {
        var rows = foods.aggregateAnalysisMeals(memberId, start, end);
        if (rows.size() > 4) throw new IllegalStateException("끼니 집계가 올바르지 않습니다.");
        var seen = new HashSet<String>(); List<MealSummary> result = new ArrayList<>(rows.size());
        for (var row : rows) {
            if (row == null || row.getMealType() == null || !seen.add(row.getMealType().name())
                    || row.getRecordedDays() < 1 || row.getRecordedDays() > days)
                throw new IllegalStateException("끼니 집계가 올바르지 않습니다.");
            long count = positiveCount(row.getRecordCount());
            if (row.getRecordedDays() > count) throw new IllegalStateException("끼니 기록일이 올바르지 않습니다.");
            result.add(new MealSummary(row.getMealType().name(), Math.toIntExact(row.getRecordedDays()), count,
                    complete(row.getCalories(), row.getCaloriesCount(), count),
                    complete(row.getCarbohydrate(), row.getCarbohydrateCount(), count),
                    complete(row.getProtein(), row.getProteinCount(), count),
                    complete(row.getFat(), row.getFatCount(), count)));
        }
        return result;
    }

    private WeightContext weight(Long memberId, Member member, LocalDate start, LocalDate end) {
        if (weights == null) return new WeightContext(null, null, "UNKNOWN");
        var rows = weights.findByMemberIdAndDateBetweenOrderByDateAsc(memberId, start, end,
                PageRequest.of(0, MAX_DAYS + 1));
        int days = Math.toIntExact(ChronoUnit.DAYS.between(start, end) + 1);
        if (rows == null || rows.size() > days) throw new IllegalStateException("체중 관찰 건수가 올바르지 않습니다.");
        List<WeightObservation> observations = new ArrayList<>(rows.size());
        LocalDate previousDate = null;
        for (var record : rows) {
            validWeight(record, memberId, end);
            dateInRange(record.getDate(), start, end);
            if (previousDate != null && !record.getDate().isAfter(previousDate))
                throw new IllegalStateException("체중 관찰 날짜가 올바르지 않습니다.");
            observations.add(new WeightObservation(record.getDate(), record.getWeight()));
            previousDate = record.getDate();
        }
        BigDecimal goal = member.isProfileCompleted() && member.getGoalWeight() != null
                && member.getGoalWeight().signum() > 0 ? member.getGoalWeight() : null;
        WeightTrend trend = null;
        if (observations.size() >= 2) {
            var first = observations.get(0); var last = observations.get(observations.size() - 1);
            String progress = "UNKNOWN";
            if (goal != null) {
                int gapChange = last.weight().subtract(goal).abs().compareTo(first.weight().subtract(goal).abs());
                progress = gapChange < 0 ? "TOWARD" : gapChange > 0 ? "AWAY" : "UNCHANGED";
            }
            trend = new WeightTrend(first.date(), first.weight(), last.date(), last.weight(), observations.size(),
                    last.weight().subtract(first.weight()), goal, progress);
        }
        var found = weights.findFirstByMemberIdAndDateLessThanEqualOrderByDateDesc(memberId, end);
        if (found.isEmpty()) return new WeightContext(null, null, "UNKNOWN", observations, trend);
        var record = found.get();
        validWeight(record, memberId, end);
        String direction = goal == null || goal.signum() <= 0 ? "UNKNOWN"
                : goal.compareTo(record.getWeight()) < 0 ? "LOSS" : goal.compareTo(record.getWeight()) > 0 ? "GAIN" : "MAINTAIN";
        return new WeightContext(record.getWeight(), record.getDate(), direction, observations, trend);
    }

    private static void validWeight(com.example.myserver.domain.weight.WeightRecord record, Long memberId,
            LocalDate end) {
        if (record == null || record.getDate() == null || record.getDate().isAfter(end) || record.getWeight() == null
                || record.getWeight().signum() <= 0 || record.getMember() == null
                || !memberId.equals(record.getMember().getId())) throw new IllegalStateException("체중 관찰이 올바르지 않습니다.");
    }

    private static String name(String raw) {
        if (raw == null) throw new IllegalStateException("기록명이 올바르지 않습니다.");
        String normalized = Normalizer.normalize(raw, Normalizer.Form.NFC)
                .replaceAll("[\\p{Cntrl}\\p{Cf}]", " ").replaceAll("\\s+", " ").strip();
        if (normalized.isEmpty()) throw new IllegalStateException("기록명이 올바르지 않습니다.");
        if (normalized.length() <= 80) return normalized;
        int limit = Character.isHighSurrogate(normalized.charAt(79)) ? 79 : 80;
        return normalized.substring(0, limit);
    }

    private static void dateInRange(LocalDate date, LocalDate start, LocalDate end) {
        if (date == null || date.isBefore(start) || date.isAfter(end)) throw new IllegalStateException("관찰 날짜가 올바르지 않습니다.");
    }

    private static void nonnegative(Number value) {
        if (value != null && new BigDecimal(value.toString()).signum() < 0) throw new IllegalStateException("기록 수치가 올바르지 않습니다.");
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
        if (presentCount != recordCount) return null;
        if (sum == null) throw new IllegalStateException("기록 집계 결과의 측정값이 올바르지 않습니다.");
        if (sum instanceof Number number) nonnegative(number);
        return sum;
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
