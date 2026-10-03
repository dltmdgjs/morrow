package com.example.myserver.service;

import com.example.myserver.domain.exercise.ExerciseRecord;
import com.example.myserver.domain.food.FoodRecord;
import com.example.myserver.domain.food.MealType;
import com.example.myserver.domain.member.Member;
import com.example.myserver.domain.weight.WeightRecord;
import com.example.myserver.dto.ai.AiHealthContext;
import com.example.myserver.dto.ai.AiHealthContext.DailyHealthSnapshot;
import com.example.myserver.dto.ai.AiHealthContext.ExercisePattern;
import com.example.myserver.dto.ai.AiHealthContext.ExerciseTypeSummary;
import com.example.myserver.dto.ai.AiHealthContext.FoodFrequency;
import com.example.myserver.dto.ai.AiHealthContext.MealPattern;
import com.example.myserver.dto.ai.AiHealthContext.PeriodComparison;
import com.example.myserver.dto.ai.AiHealthContext.ProfileContext;
import com.example.myserver.dto.health.HealthSummaryResponse;
import com.example.myserver.repository.ExerciseRecordRepository;
import com.example.myserver.repository.FoodRecordRepository;
import com.example.myserver.repository.WeightRecordRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Service
public class AiHealthContextService {
    private static final int PERIOD_DAYS = 7;
    private static final int MAX_FREQUENT_FOODS = 10;
    private static final int MAX_EXERCISE_TYPES = 10;
    private static final int MAX_LABEL_CODE_POINTS = 60;
    private static final Pattern WHITESPACE = Pattern.compile("\\s+", Pattern.UNICODE_CHARACTER_CLASS);

    private final MemberService members;
    private final HealthSummaryService healthSummaries;
    private final WeightRecordRepository weights;
    private final FoodRecordRepository foods;
    private final ExerciseRecordRepository exercises;
    private final Clock clock;

    public AiHealthContextService(
            MemberService members,
            HealthSummaryService healthSummaries,
            WeightRecordRepository weights,
            FoodRecordRepository foods,
            ExerciseRecordRepository exercises,
            Clock clock) {
        this.members = members;
        this.healthSummaries = healthSummaries;
        this.weights = weights;
        this.foods = foods;
        this.exercises = exercises;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public AiHealthContext create(Long memberId) {
        LocalDate currentEnd = LocalDate.now(clock);
        LocalDate currentStart = currentEnd.minusDays(PERIOD_DAYS - 1L);
        LocalDate previousEnd = currentStart.minusDays(1);
        LocalDate previousStart = previousEnd.minusDays(PERIOD_DAYS - 1L);

        Member member = members.require(memberId);
        List<WeightRecord> allWeights =
                weights.findByMemberIdAndDateBetweenOrderByDateAsc(memberId, previousStart, currentEnd);
        List<FoodRecord> allFoods =
                foods.findByMemberIdAndDateBetweenOrderByDateAscIdAsc(memberId, previousStart, currentEnd);
        List<ExerciseRecord> allExercises =
                exercises.findByMemberIdAndDateBetweenOrderByDateAscIdAsc(memberId, previousStart, currentEnd);

        PeriodRecords<WeightRecord> weightPeriods = split(allWeights, WeightRecord::getDate, currentStart);
        PeriodRecords<FoodRecord> foodPeriods = split(allFoods, FoodRecord::getDate, currentStart);
        PeriodRecords<ExerciseRecord> exercisePeriods = split(allExercises, ExerciseRecord::getDate, currentStart);

        HealthSummaryResponse current = healthSummaries.summarize(
                member,
                currentStart,
                currentEnd,
                weightPeriods.current(),
                foodPeriods.current(),
                exercisePeriods.current());
        HealthSummaryResponse previous = healthSummaries.summarize(
                member,
                previousStart,
                previousEnd,
                weightPeriods.previous(),
                foodPeriods.previous(),
                exercisePeriods.previous());

        return new AiHealthContext(
                profile(member, current),
                current,
                previous,
                comparison(current, previous),
                dailyTrend(
                        currentStart,
                        currentEnd,
                        weightPeriods.current(),
                        foodPeriods.current(),
                        exercisePeriods.current()),
                mealPattern(foodPeriods.current()),
                exercisePattern(exercisePeriods.current()));
    }

    private static ProfileContext profile(Member member, HealthSummaryResponse current) {
        boolean completed = member.isProfileCompleted();
        return new ProfileContext(
                completed,
                completed ? member.getGender() : null,
                completed ? member.getAge() : null,
                completed ? member.getHeight() : null,
                current.weight().latestWeight(),
                completed ? member.getGoalWeight() : null,
                completed ? member.getDailyCalorieGoal() : null,
                completed ? member.getActivityLevel() : null);
    }

    private static PeriodComparison comparison(
            HealthSummaryResponse current,
            HealthSummaryResponse previous) {
        return new PeriodComparison(
                subtractNullable(current.weight().change(), previous.weight().change()),
                subtractNullable(
                        current.nutrition().averageCaloriesPerRecordedDay(),
                        previous.nutrition().averageCaloriesPerRecordedDay()),
                subtractNullable(
                        current.recordSummary().foodRecordCompletionRate(),
                        previous.recordSummary().foodRecordCompletionRate()),
                current.exercise().exerciseDays() - previous.exercise().exerciseDays(),
                current.exercise().totalMinutes() - previous.exercise().totalMinutes(),
                current.exercise().totalCaloriesBurned() - previous.exercise().totalCaloriesBurned());
    }

    private static List<DailyHealthSnapshot> dailyTrend(
            LocalDate start,
            LocalDate end,
            List<WeightRecord> weightRecords,
            List<FoodRecord> foodRecords,
            List<ExerciseRecord> exerciseRecords) {
        Map<LocalDate, BigDecimal> weightByDate = weightRecords.stream().collect(Collectors.toMap(
                WeightRecord::getDate,
                WeightRecord::getWeight,
                (first, second) -> second,
                LinkedHashMap::new));
        Map<LocalDate, List<FoodRecord>> foodByDate =
                foodRecords.stream().collect(Collectors.groupingBy(FoodRecord::getDate));
        Map<LocalDate, List<ExerciseRecord>> exerciseByDate =
                exerciseRecords.stream().collect(Collectors.groupingBy(ExerciseRecord::getDate));

        return start.datesUntil(end.plusDays(1))
                .map(date -> snapshot(
                        date,
                        weightByDate.get(date),
                        foodByDate.getOrDefault(date, List.of()),
                        exerciseByDate.getOrDefault(date, List.of())))
                .toList();
    }

    private static DailyHealthSnapshot snapshot(
            LocalDate date,
            BigDecimal weight,
            List<FoodRecord> foodRecords,
            List<ExerciseRecord> exerciseRecords) {
        boolean foodRecorded = !foodRecords.isEmpty();
        boolean exerciseRecorded = !exerciseRecords.isEmpty();

        return new DailyHealthSnapshot(
                date,
                weight,
                foodRecorded ? foodRecords.stream().mapToLong(FoodRecord::getCalories).sum() : null,
                foodRecorded ? sumDecimal(foodRecords, FoodRecord::getCarbohydrate) : null,
                foodRecorded ? sumDecimal(foodRecords, FoodRecord::getProtein) : null,
                foodRecorded ? sumDecimal(foodRecords, FoodRecord::getFat) : null,
                exerciseRecorded ? exerciseRecords.stream().mapToLong(ExerciseRecord::getDuration).sum() : null,
                exerciseRecorded
                        ? exerciseRecords.stream().mapToLong(ExerciseRecord::getCaloriesBurned).sum()
                        : null,
                foodRecorded,
                weight != null,
                exerciseRecorded);
    }

    private static MealPattern mealPattern(List<FoodRecord> records) {
        Map<MealType, Set<LocalDate>> datesByMeal = new EnumMap<>(MealType.class);
        for (MealType type : MealType.values()) {
            datesByMeal.put(type, new HashSet<>());
        }

        Map<String, NameFrequency> frequencies = new HashMap<>();
        for (FoodRecord record : records) {
            datesByMeal.get(record.getMealType()).add(record.getDate());
            String label = truncate(sanitize(record.getFoodName()));
            if (label.isEmpty()) {
                continue;
            }
            String key = normalizeKey(label);
            frequencies.computeIfAbsent(key, ignored -> new NameFrequency(label)).increment();
        }

        List<FoodFrequency> frequentFoods = frequencies.entrySet().stream()
                .sorted(Map.Entry.<String, NameFrequency>comparingByValue(
                                Comparator.comparingLong(NameFrequency::count).reversed())
                        .thenComparing(Map.Entry::getKey))
                .limit(MAX_FREQUENT_FOODS)
                .map(entry -> new FoodFrequency(
                        entry.getValue().label(),
                        entry.getValue().count()))
                .toList();

        return new MealPattern(
                datesByMeal.get(MealType.BREAKFAST).size(),
                datesByMeal.get(MealType.LUNCH).size(),
                datesByMeal.get(MealType.DINNER).size(),
                datesByMeal.get(MealType.SNACK).size(),
                frequentFoods);
    }

    private static ExercisePattern exercisePattern(List<ExerciseRecord> records) {
        Map<String, ExerciseAccumulator> byName = new HashMap<>();
        for (ExerciseRecord record : records) {
            String label = truncate(sanitize(record.getExerciseName()));
            if (label.isEmpty()) {
                continue;
            }
            Long exerciseMasterId = record.getExerciseMasterId();
            String key = exerciseMasterId == null
                    ? "legacy:" + normalizeKey(label)
                    : "master:" + exerciseMasterId;
            byName.computeIfAbsent(key, ignored -> new ExerciseAccumulator(label)).add(record);
        }

        List<ExerciseTypeSummary> exerciseTypes = byName.entrySet().stream()
                .sorted(Map.Entry.<String, ExerciseAccumulator>comparingByValue(
                                Comparator.comparingLong(ExerciseAccumulator::count).reversed()
                                        .thenComparing(
                                                Comparator.comparingLong(ExerciseAccumulator::totalMinutes)
                                                        .reversed()))
                        .thenComparing(Map.Entry::getKey))
                .limit(MAX_EXERCISE_TYPES)
                .map(entry -> entry.getValue().toSummary())
                .toList();
        return new ExercisePattern(exerciseTypes);
    }

    private static <T> PeriodRecords<T> split(
            List<T> records,
            Function<T, LocalDate> dateExtractor,
            LocalDate currentStart) {
        List<T> previous = new ArrayList<>();
        List<T> current = new ArrayList<>();
        for (T record : records) {
            if (dateExtractor.apply(record).isBefore(currentStart)) {
                previous.add(record);
            } else {
                current.add(record);
            }
        }
        return new PeriodRecords<>(List.copyOf(previous), List.copyOf(current));
    }

    private static <T> BigDecimal sumDecimal(
            List<T> records,
            Function<T, BigDecimal> valueExtractor) {
        return records.stream().map(valueExtractor).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static BigDecimal subtractNullable(BigDecimal current, BigDecimal previous) {
        return current == null || previous == null ? null : current.subtract(previous);
    }

    private static String sanitize(String value) {
        if (value == null) {
            return "";
        }
        StringBuilder cleaned = new StringBuilder(value.length());
        value.codePoints().forEach(codePoint -> {
            int type = Character.getType(codePoint);
            if (Character.isISOControl(codePoint) || type == Character.FORMAT) {
                cleaned.append(' ');
            } else {
                cleaned.appendCodePoint(codePoint);
            }
        });
        return WHITESPACE.matcher(cleaned).replaceAll(" ").strip();
    }

    private static String normalizeKey(String value) {
        return value.toLowerCase(Locale.ROOT);
    }

    private static String truncate(String value) {
        if (value.codePointCount(0, value.length()) <= MAX_LABEL_CODE_POINTS) {
            return value;
        }
        return value.substring(0, value.offsetByCodePoints(0, MAX_LABEL_CODE_POINTS));
    }

    private record PeriodRecords<T>(List<T> previous, List<T> current) {}

    private static final class NameFrequency {
        private final String label;
        private long count;

        private NameFrequency(String label) {
            this.label = label;
        }

        private void increment() {
            count++;
        }

        private String label() {
            return label;
        }

        private long count() {
            return count;
        }
    }

    private static final class ExerciseAccumulator {
        private final String label;
        private long count;
        private long totalMinutes;
        private long totalCaloriesBurned;

        private ExerciseAccumulator(String label) {
            this.label = label;
        }

        private void add(ExerciseRecord record) {
            count++;
            totalMinutes += record.getDuration();
            totalCaloriesBurned += record.getCaloriesBurned();
        }

        private long count() {
            return count;
        }

        private long totalMinutes() {
            return totalMinutes;
        }

        private ExerciseTypeSummary toSummary() {
            return new ExerciseTypeSummary(
                    label,
                    count,
                    totalMinutes,
                    totalCaloriesBurned);
        }
    }
}
