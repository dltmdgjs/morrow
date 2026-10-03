package com.example.myserver.service;

import com.example.myserver.domain.exercise.ExerciseRecord;
import com.example.myserver.domain.food.FoodRecord;
import com.example.myserver.domain.weight.WeightRecord;
import com.example.myserver.dto.chat.tool.AiChatToolDateRangeRequest;
import com.example.myserver.dto.chat.tool.AiChatToolDateRequest;
import com.example.myserver.dto.chat.tool.DailyRecordToolResult;
import com.example.myserver.dto.chat.tool.ExerciseRecordsToolResult;
import com.example.myserver.dto.chat.tool.FoodRecordsToolResult;
import com.example.myserver.dto.chat.tool.HealthSummaryToolResult;
import com.example.myserver.dto.chat.tool.WeightHistoryToolResult;
import com.example.myserver.dto.health.HealthSummaryResponse;
import com.example.myserver.dto.record.DailyRecordResponse;
import com.example.myserver.repository.ExerciseRecordRepository;
import com.example.myserver.repository.FoodRecordRepository;
import com.example.myserver.repository.WeightRecordRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** Read-only, member-scoped facts exposed to AI through a separate request-bound Tool wrapper. */
@Service
public class AiHealthDataToolService {
    static final int MAX_WEIGHT_DAYS = 366;
    static final int MAX_FOOD_DAYS = 90;
    static final int MAX_EXERCISE_DAYS = 90;
    static final int MAX_HEALTH_SUMMARY_DAYS = 366;
    static final int MAX_WEIGHT_RECORDS = 366;
    static final int MAX_FOOD_RECORDS = 200;
    static final int MAX_EXERCISE_RECORDS = 200;
    static final int MAX_DAILY_FOOD_RECORDS = 200;
    static final int MAX_DAILY_EXERCISE_RECORDS = 200;

    private static final Logger log = LoggerFactory.getLogger(AiHealthDataToolService.class);

    private final WeightRecordRepository weights;
    private final FoodRecordRepository foods;
    private final ExerciseRecordRepository exercises;
    private final DailyRecordService dailyRecords;
    private final HealthSummaryService healthSummaries;
    private final Clock clock;

    public AiHealthDataToolService(
            WeightRecordRepository weights,
            FoodRecordRepository foods,
            ExerciseRecordRepository exercises,
            DailyRecordService dailyRecords,
            HealthSummaryService healthSummaries,
            Clock clock) {
        this.weights = weights;
        this.foods = foods;
        this.exercises = exercises;
        this.dailyRecords = dailyRecords;
        this.healthSummaries = healthSummaries;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public WeightHistoryToolResult getWeightHistory(
            Long memberId, AiChatToolDateRangeRequest request) {
        long startedAt = System.nanoTime();
        DateRange range = validateRange(request, MAX_WEIGHT_DAYS);
        requireMemberId(memberId);
        List<WeightRecord> fetched = weights.findByMemberIdAndDateBetweenOrderByDateAsc(
                memberId,
                range.startDate(),
                range.endDate(),
                PageRequest.of(0, MAX_WEIGHT_RECORDS + 1));
        boolean truncated = fetched.size() > MAX_WEIGHT_RECORDS;
        List<WeightHistoryToolResult.WeightFact> records = fetched.stream()
                .limit(MAX_WEIGHT_RECORDS)
                .map(record -> new WeightHistoryToolResult.WeightFact(
                        record.getDate(), record.getWeight()))
                .toList();
        BigDecimal firstWeight = records.isEmpty() ? null : records.get(0).weight();
        BigDecimal latestWeight = records.isEmpty()
                ? null : records.get(records.size() - 1).weight();
        BigDecimal change = firstWeight == null || latestWeight == null
                ? null : latestWeight.subtract(firstWeight);
        WeightHistoryToolResult result = new WeightHistoryToolResult(
                range.startDate(),
                range.endDate(),
                fetched.size(),
                records.size(),
                truncated,
                firstWeight,
                latestWeight,
                change,
                records);
        logRange("getWeightHistory", memberId, range, records.size(), truncated, startedAt);
        return result;
    }

    @Transactional(readOnly = true)
    public FoodRecordsToolResult getFoodRecords(
            Long memberId, AiChatToolDateRangeRequest request) {
        long startedAt = System.nanoTime();
        DateRange range = validateRange(request, MAX_FOOD_DAYS);
        requireMemberId(memberId);
        long recordCount = foods.countByMemberIdAndDateBetween(
                memberId, range.startDate(), range.endDate());
        List<FoodRecordsToolResult.FoodFact> records = foods
                .findByMemberIdAndDateBetweenOrderByDateAscIdAsc(
                        memberId,
                        range.startDate(),
                        range.endDate(),
                        PageRequest.of(0, MAX_FOOD_RECORDS))
                .stream()
                .map(AiHealthDataToolService::foodFact)
                .toList();
        boolean truncated = recordCount > records.size();
        FoodRecordsToolResult result = new FoodRecordsToolResult(
                range.startDate(),
                range.endDate(),
                recordCount,
                records.size(),
                truncated,
                records);
        logRange("getFoodRecords", memberId, range, records.size(), truncated, startedAt);
        return result;
    }

    @Transactional(readOnly = true)
    public ExerciseRecordsToolResult getExerciseRecords(
            Long memberId, AiChatToolDateRangeRequest request) {
        long startedAt = System.nanoTime();
        DateRange range = validateRange(request, MAX_EXERCISE_DAYS);
        requireMemberId(memberId);
        long recordCount = exercises.countByMemberIdAndDateBetween(
                memberId, range.startDate(), range.endDate());
        List<ExerciseRecordsToolResult.ExerciseFact> records = exercises
                .findByMemberIdAndDateBetweenOrderByDateAscIdAsc(
                        memberId,
                        range.startDate(),
                        range.endDate(),
                        PageRequest.of(0, MAX_EXERCISE_RECORDS))
                .stream()
                .map(AiHealthDataToolService::exerciseFact)
                .toList();
        boolean truncated = recordCount > records.size();
        ExerciseRecordsToolResult result = new ExerciseRecordsToolResult(
                range.startDate(),
                range.endDate(),
                recordCount,
                records.size(),
                truncated,
                records);
        logRange("getExerciseRecords", memberId, range, records.size(), truncated, startedAt);
        return result;
    }

    @Transactional(readOnly = true)
    public DailyRecordToolResult getDailyRecord(
            Long memberId, AiChatToolDateRequest request) {
        long startedAt = System.nanoTime();
        LocalDate date = validateDate(request);
        DailyRecordResponse source = dailyRecords.get(memberId, date);
        int foodRecordCount = source.foods().size();
        List<DailyRecordToolResult.FoodFact> foodFacts = source.foods().stream()
                .limit(MAX_DAILY_FOOD_RECORDS)
                .map(record -> new DailyRecordToolResult.FoodFact(
                        record.mealType(),
                        record.foodName(),
                        record.calories(),
                        record.carbohydrate(),
                        record.protein(),
                        record.fat()))
                .toList();
        int exerciseRecordCount = source.exercises().size();
        List<DailyRecordToolResult.ExerciseFact> exerciseFacts = source.exercises().stream()
                .limit(MAX_DAILY_EXERCISE_RECORDS)
                .map(record -> new DailyRecordToolResult.ExerciseFact(
                        record.exerciseName(),
                        record.duration(),
                        record.caloriesBurned()))
                .toList();
        DailyRecordToolResult result = new DailyRecordToolResult(
                source.date(),
                source.weight() == null ? null : source.weight().weight(),
                new DailyRecordToolResult.NutritionFact(
                        source.nutritionSummary().totalCalories(),
                        source.nutritionSummary().carbohydrate(),
                        source.nutritionSummary().protein(),
                        source.nutritionSummary().fat()),
                new DailyRecordToolResult.ExerciseSummaryFact(
                        source.exerciseSummary().totalCaloriesBurned(),
                        source.exerciseSummary().totalDuration()),
                foodRecordCount,
                foodFacts.size(),
                foodRecordCount > foodFacts.size(),
                foodFacts,
                exerciseRecordCount,
                exerciseFacts.size(),
                exerciseRecordCount > exerciseFacts.size(),
                exerciseFacts);
        log.info(
                "AI health tool completed tool=getDailyRecord memberId={} date={} foodReturnedCount={} foodTruncated={} exerciseReturnedCount={} exerciseTruncated={} elapsedMs={}",
                memberId,
                date,
                foodFacts.size(),
                result.foodTruncated(),
                exerciseFacts.size(),
                result.exerciseTruncated(),
                elapsedMillis(startedAt));
        return result;
    }

    @Transactional(readOnly = true)
    public HealthSummaryToolResult getHealthSummary(
            Long memberId, AiChatToolDateRangeRequest request) {
        long startedAt = System.nanoTime();
        DateRange range = validateRange(request, MAX_HEALTH_SUMMARY_DAYS);
        HealthSummaryResponse source = healthSummaries.get(
                memberId, range.startDate(), range.endDate());
        HealthSummaryToolResult result = new HealthSummaryToolResult(
                source.period(),
                source.weight(),
                source.nutrition(),
                source.exercise(),
                source.recordSummary());
        log.info(
                "AI health tool completed tool=getHealthSummary memberId={} startDate={} endDate={} rangeDays={} elapsedMs={}",
                memberId,
                range.startDate(),
                range.endDate(),
                range.days(),
                elapsedMillis(startedAt));
        return result;
    }

    private static void requireMemberId(Long memberId) {
        if (memberId == null || memberId <= 0) {
            throw new IllegalArgumentException("회원 식별자가 올바르지 않습니다.");
        }
    }

    private DateRange validateRange(AiChatToolDateRangeRequest request, int maximumDays) {
        if (request == null) throw new IllegalArgumentException("날짜 범위가 필요합니다.");
        LocalDate startDate = parseDate(request.startDate(), "startDate");
        LocalDate endDate = parseDate(request.endDate(), "endDate");
        if (startDate.isAfter(endDate)) {
            throw new IllegalArgumentException("startDate는 endDate보다 늦을 수 없습니다.");
        }
        LocalDate today = LocalDate.now(clock);
        if (startDate.isAfter(today)) {
            throw new IllegalArgumentException("미래 날짜는 조회할 수 없습니다.");
        }
        // Models commonly express an in-progress month/week using its calendar end.
        // Clamp only the end so current-period questions remain useful while no future
        // record can enter the query or result contract.
        LocalDate effectiveEndDate = endDate.isAfter(today) ? today : endDate;
        long days = ChronoUnit.DAYS.between(startDate, effectiveEndDate) + 1L;
        if (days > maximumDays) {
            throw new IllegalArgumentException(
                    "조회 기간은 최대 " + maximumDays + "일입니다.");
        }
        return new DateRange(startDate, effectiveEndDate, days);
    }

    private LocalDate validateDate(AiChatToolDateRequest request) {
        if (request == null) throw new IllegalArgumentException("날짜가 필요합니다.");
        LocalDate date = parseDate(request.date(), "date");
        rejectFuture(date);
        return date;
    }

    private LocalDate parseDate(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + "는 yyyy-MM-dd 형식이어야 합니다.");
        }
        try {
            return LocalDate.parse(value);
        } catch (DateTimeParseException exception) {
            throw new IllegalArgumentException(
                    field + "는 yyyy-MM-dd 형식이어야 합니다.");
        }
    }

    private void rejectFuture(LocalDate date) {
        if (date.isAfter(LocalDate.now(clock))) {
            throw new IllegalArgumentException("미래 날짜는 조회할 수 없습니다.");
        }
    }

    private static FoodRecordsToolResult.FoodFact foodFact(FoodRecord record) {
        return new FoodRecordsToolResult.FoodFact(
                record.getDate(),
                record.getMealType(),
                record.getFoodName(),
                record.getCalories(),
                record.getCarbohydrate(),
                record.getProtein(),
                record.getFat());
    }

    private static ExerciseRecordsToolResult.ExerciseFact exerciseFact(
            ExerciseRecord record) {
        return new ExerciseRecordsToolResult.ExerciseFact(
                record.getDate(),
                record.getExerciseName(),
                record.getDuration(),
                record.getCaloriesBurned());
    }

    private void logRange(
            String tool,
            Long memberId,
            DateRange range,
            int returnedCount,
            boolean truncated,
            long startedAt) {
        log.info(
                "AI health tool completed tool={} memberId={} startDate={} endDate={} rangeDays={} returnedCount={} truncated={} elapsedMs={}",
                tool,
                memberId,
                range.startDate(),
                range.endDate(),
                range.days(),
                returnedCount,
                truncated,
                elapsedMillis(startedAt));
    }

    private static long elapsedMillis(long startedAt) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt);
    }

    private record DateRange(LocalDate startDate, LocalDate endDate, long days) {}
}
