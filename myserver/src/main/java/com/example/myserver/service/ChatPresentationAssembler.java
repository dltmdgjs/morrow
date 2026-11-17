package com.example.myserver.service;

import com.example.myserver.dto.ai.AiHealthContext;
import com.example.myserver.dto.chat.ChatPresentationResponse;
import com.example.myserver.dto.chat.ChatPresentationResponse.Block;
import com.example.myserver.dto.chat.ChatPresentationResponse.EnergyPoint;
import com.example.myserver.dto.chat.ChatPresentationResponse.MealOption;
import com.example.myserver.dto.chat.ChatPresentationResponse.Nutrition;
import com.example.myserver.dto.chat.ChatPresentationResponse.AnalysisOption;
import com.example.myserver.dto.chat.ChatPresentationResponse.WorkoutOption;
import com.example.myserver.dto.exercise.ExerciseMasterSearchResponse;
import com.example.myserver.domain.exercise.ExerciseInputType;
import com.example.myserver.dto.chat.tool.RecordAnalysisToolResult;
import com.example.myserver.dto.chat.tool.AiChatToolDateRangeRequest;
import com.example.myserver.dto.chat.tool.DailyRecordToolResult;
import com.example.myserver.dto.chat.tool.ExerciseRecordsToolResult;
import com.example.myserver.dto.chat.tool.FoodRecordsToolResult;
import com.example.myserver.dto.chat.tool.HealthSummaryToolResult;
import com.example.myserver.dto.food.FoodMasterSearchResponse;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.Clock;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Builds a bounded snapshot from actual member-bound health-tool output and offered catalog IDs.
 * No assistant prose or model-supplied nutrition value is read by this service.
 */
@Service
public class ChatPresentationAssembler {
    private static final int MAX_TOOL_JSON_LENGTH = 262_144;
    private static final int MAX_GRAPH_DAYS = 31;
    private final ObjectMapper mapper;
    private final FoodMasterService foods;
    private final AiHealthDataToolService healthData;
    private final ExerciseMasterService exercises;
    private final Clock clock;

    public ChatPresentationAssembler(ObjectMapper mapper, FoodMasterService foods, AiHealthDataToolService healthData) {
        this(mapper, foods, healthData, null, Clock.system(ZoneId.of("Asia/Seoul")));
    }

    @Autowired
    public ChatPresentationAssembler(ObjectMapper mapper, FoodMasterService foods, AiHealthDataToolService healthData,
            ExerciseMasterService exercises, Clock clock) {
        this.mapper = mapper;
        this.foods = foods;
        this.healthData = healthData;
        this.exercises = exercises;
        this.clock = clock;
    }

    public Attempt newAttempt(Long memberId, AiHealthContext context) {
        return new Attempt(memberId, context);
    }

    public record MealSelection(Long foodMasterId, Double amount, String reason) {}
    public record WorkoutSelection(Long exerciseMasterId, Integer durationMinutes, String reason) {}

    /** One request/attempt only. Never shared between users, rooms, retries or provider calls. */
    public final class Attempt {
        private final Long memberId;
        private Nutrition targets;
        private final LocalDate contextDate;
        private final LocalDate workoutDate;
        private final TreeMap<LocalDate, Point> daily = new TreeMap<>();
        private final Map<Long, FoodMasterSearchResponse> offered = new LinkedHashMap<>();
        private final Map<Long, ExerciseMasterSearchResponse> offeredExercises = new LinkedHashMap<>();
        private final Set<String> loadedSummaryRanges = new LinkedHashSet<>();
        private final Set<String> loadedExerciseRanges = new LinkedHashSet<>();
        private List<MealOption> meals = List.of();
        private List<AnalysisOption> analysisOptions = List.of();
        private List<WorkoutOption> workouts = List.of();
        private int exerciseSearches;
        private LocalDate nutritionDate;
        private Range graphRange;
        private boolean actualHealthRead;
        private ChatPresentationResponse.RecordInsight recordInsight;
        private List<ChatPresentationResponse.EvidenceCard> recordEvidenceCards = List.of();
        private int searches;

        private Attempt(Long memberId, AiHealthContext context) {
            this.memberId = memberId;
            targets = targets(context == null ? null : context.profile());
            contextDate = context == null || context.currentPeriod() == null
                    || context.currentPeriod().period() == null ? null : context.currentPeriod().period().endDate();
            workoutDate = LocalDate.ofInstant(clock.instant(), ZoneId.of("Asia/Seoul"));
        }

        /** Called with raw output of an allowed tool after the delegate actually succeeds. */
        public synchronized void accept(String toolName, String resultJson) {
            if (toolName == null || resultJson == null || resultJson.length() > MAX_TOOL_JSON_LENGTH) return;
            try {
                switch (toolName) {
                    case "getDailyRecord" -> dailyRecord(mapper.readValue(resultJson, DailyRecordToolResult.class));
                    case "getFoodRecords" -> foodRecords(mapper.readValue(resultJson, FoodRecordsToolResult.class));
                    case "getExerciseRecords" -> exerciseRecords(mapper.readValue(resultJson, ExerciseRecordsToolResult.class));
                    case "getHealthSummary" -> summary(mapper.readValue(resultJson, HealthSummaryToolResult.class));
                    case "getRecordAnalysis" -> recordAnalysis(mapper.readValue(resultJson, RecordAnalysisToolResult.class));
                    default -> { }
                }
            } catch (JsonProcessingException | IllegalArgumentException invalidOutput) {
                // A malformed optional visualization must not interrupt an otherwise valid answer.
            }
        }

        public synchronized void showRecordAnalysisOptions(List<AnalysisOption> options) {
            analysisOptions = options == null ? List.of() : List.copyOf(options);
        }

        public synchronized void showRecordInsight(ChatPresentationResponse.RecordInsight insight) {
            showRecordInsight(insight, List.of());
        }

        public synchronized void showRecordInsight(ChatPresentationResponse.RecordInsight insight,
                List<ChatPresentationResponse.EvidenceCard> evidenceCards) {
            if (actualHealthRead && graphRange != null) {
                recordInsight = insight;
                recordEvidenceCards = evidenceCards == null ? List.of() : List.copyOf(evidenceCards);
            }
        }

        /** Public catalog read. IDs offered here are the only IDs accepted by selectMeals. */
        public synchronized List<FoodMasterSearchResponse> searchMealCandidates(String keyword) {
            if (++searches > 3 || offered.size() >= 15) return List.of();
            List<FoodMasterSearchResponse> candidates = foods.search(keyword, 5);
            List<FoodMasterSearchResponse> accepted = candidates.stream()
                    .filter(Objects::nonNull)
                    .filter(candidate -> candidate.id() != null && candidate.id() > 0
                            && candidate.baseUnit() != null && positive(candidate.baseAmount()))
                    .limit(5).toList();
            for (FoodMasterSearchResponse candidate : accepted) offered.put(candidate.id(), candidate);
            return accepted;
        }

        /** The model selects references/portions, not nutrition. Selecting never writes a food record. */
        public synchronized List<MealOption> selectMeals(List<MealSelection> selections) {
            List<MealOption> selected = new ArrayList<>();
            Set<Long> seen = new LinkedHashSet<>();
            if (selections != null) for (MealSelection selection : selections.stream().limit(3).toList()) {
                if (selection == null || !offered.containsKey(selection.foodMasterId())
                        || !seen.add(selection.foodMasterId())) continue;
                FoodMasterSearchResponse source = offered.get(selection.foodMasterId());
                Double amount = selection.amount();
                if (amount == null) amount = positive(source.servingWeight())
                        ? source.servingWeight().doubleValue() : source.baseAmount().doubleValue();
                if (!validValue(amount) || amount <= 0 || amount > 2_000
                        || BigDecimal.valueOf(amount).stripTrailingZeros().scale() > 2) continue;
                BigDecimal multiplier = BigDecimal.valueOf(amount).divide(source.baseAmount(), 8, RoundingMode.HALF_UP);
                if (multiplier.compareTo(BigDecimal.valueOf(20)) > 0) continue;
                String reason = cleanReason(selection.reason());
                BigDecimal portion = BigDecimal.valueOf(amount);
                selected.add(new MealOption(source.id(), source.name(), amount, source.baseUnit().value(),
                        new Nutrition(scale(source.calories(), portion, source.baseAmount()), scale(source.carbohydrate(), portion, source.baseAmount()),
                                scale(source.protein(), portion, source.baseAmount()), scale(source.fat(), portion, source.baseAmount())),
                        reason, "음식 영양정보 데이터"));
            }
            meals = List.copyOf(selected);
            return meals;
        }

        /** Public catalog only: no health data, calories or exercise record is read/written. */
        public synchronized List<ExerciseMasterSearchResponse> searchWorkoutCandidates(String keyword) {
            if (exercises == null || ++exerciseSearches > 5 || offeredExercises.size() >= 25) return List.of();
            List<ExerciseMasterSearchResponse> candidates = exercises.search(keyword).stream()
                    .filter(Objects::nonNull)
                    .filter(candidate -> candidate.id() != null && candidate.id() > 0
                            && candidate.inputType() == ExerciseInputType.DURATION)
                    .limit(5).toList();
            for (var candidate : candidates) offeredExercises.put(candidate.id(), candidate);
            return candidates;
        }

        /** Validate the whole input first. Keep the model's first choice for each activity
         * family AND role: different cardio activities are alternatives, not complements.
         * Never add removed alternatives' minutes together or fill a minimum quota.
         * This affects new proposals only, not stored cards or existing plan items. */
        public synchronized List<WorkoutOption> selectWorkouts(List<WorkoutSelection> selections) {
            if (selections == null || selections.isEmpty() || selections.size() > 5) return List.of();
            List<WorkoutOption> selected = new ArrayList<>();
            Set<Long> seen = new LinkedHashSet<>();
            Set<String> families = new LinkedHashSet<>();
            Set<WorkoutRecommendationPolicy.WorkoutRole> roles = new LinkedHashSet<>();
            int minutes = 0;
            for (var selection : selections) {
                if (selection == null || !offeredExercises.containsKey(selection.exerciseMasterId())
                        || !seen.add(selection.exerciseMasterId()) || selection.durationMinutes() == null
                        || selection.durationMinutes() < 1 || selection.durationMinutes() > 180
                        || selection.reason() == null || selection.reason().isBlank() || selection.reason().length() > 240)
                    return List.of();
                minutes += selection.durationMinutes();
                if (minutes > 240) return List.of();
                var source = offeredExercises.get(selection.exerciseMasterId());
                String reason = selection.reason().replaceAll("[\\p{Cntrl}<>#*`\\[\\]]", " ").replaceAll("\\s+", " ").strip();
                if (reason.isBlank()) return List.of();
                String family = WorkoutRecommendationPolicy.movementFamily(source.name());
                var role = WorkoutRecommendationPolicy.workoutRole(source.name(), source.category());
                if (families.contains(family) || roles.contains(role)) continue;
                families.add(family);
                roles.add(role);
                selected.add(new WorkoutOption(source.id(), source.name(), selection.durationMinutes(),
                        reason.substring(0, Math.min(reason.length(), 200))));
            }
            workouts = List.copyOf(selected);
            return workouts;
        }

        /** No relevant actual health read -> no personalized chart, even if a profile was supplied. */
        public synchronized ChatPresentationResponse presentation() {
            if (!analysisOptions.isEmpty()) {
                LocalDate start = analysisOptions.stream().map(option -> LocalDate.parse(option.startDate())).min(LocalDate::compareTo).orElseThrow();
                String end = analysisOptions.get(0).endDate();
                var response = new ChatPresentationResponse(1, List.of(new Block("RECORD_ANALYSIS_OPTIONS", "분석할 기록을 선택해 주세요",
                        start.toString(), end, null, null, List.of(), List.of(), analysisOptions)));
                return response.isValid() ? response : null;
            }
            if (!actualHealthRead && workouts.isEmpty()) return null;
            List<Block> blocks = new ArrayList<>();
            if (recordInsight != null && graphRange != null) {
                blocks.add(new Block("RECORD_INSIGHT", "기록 분석", graphRange.start.toString(), graphRange.end.toString(),
                        null, null, List.of(), List.of(), List.of(), List.of(), recordInsight, recordEvidenceCards));
            }
            if (nutritionDate != null && daily.containsKey(nutritionDate)) {
                Point source = daily.get(nutritionDate);
                blocks.add(new Block("NUTRIENT_PROGRESS", "기록된 섭취량", nutritionDate.toString(), nutritionDate.toString(),
                        source.foodRecorded ? source.nutrition() : unknownNutrition(), targets, List.of(), List.of()));
            }
            if (graphRange != null && graphRange.days() > 1 && graphRange.days() <= MAX_GRAPH_DAYS) {
                List<EnergyPoint> points = graphRange.start.datesUntil(graphRange.end.plusDays(1))
                        .map(day -> daily.getOrDefault(day, new Point()).response(day)).toList();
                blocks.add(new Block("ENERGY_TREND", "섭취·운동 기록", graphRange.start.toString(), graphRange.end.toString(),
                        null, targets, points, List.of()));
            }
            // A queried date is an analysis input, not the date of the next meal.
            // The current implementation recommends today's meals. Do not transfer yesterday's
            // intake (or an arbitrary queried date) to today's projection or record-editor action.
            // Without a server-provided current date, omit the optional meal card instead.
            LocalDate mealDate = contextDate;
            if (!meals.isEmpty() && mealDate != null) {
                Point source = daily.get(mealDate);
                blocks.add(new Block("MEAL_OPTIONS", "다음 식사 후보", mealDate.toString(), mealDate.toString(),
                        source == null || !source.foodRecorded ? unknownNutrition() : source.nutrition(), targets, List.of(), meals));
            }
            if (!workouts.isEmpty()) {
                blocks.add(new Block("WORKOUT_OPTIONS", "추천 운동", workoutDate.toString(), workoutDate.toString(),
                        null, null, List.of(), List.of(), List.of(), workouts));
            }
            if (blocks.isEmpty()) return null;
            ChatPresentationResponse result = new ChatPresentationResponse(1, blocks);
            return result.isValid() ? result : null;
        }

        private void recordAnalysis(RecordAnalysisToolResult result) {
            Range selected = result == null ? null : range(result.startDate(), result.endDate());
            if (selected == null || result.days() == null || result.days().size() != selected.days()) return;
            TreeMap<LocalDate, Point> verified = new TreeMap<>();
            for (var day : result.days()) {
                if (day == null || !selected.contains(day.date()) || verified.containsKey(day.date())
                        || day.foodRecordCount() < 0 || day.exerciseRecordCount() < 0) return;
                Point point = new Point();
                point.foodRecorded = day.foodRecordCount() > 0;
                point.exerciseRecorded = day.exerciseRecordCount() > 0;
                point.consumed = point.foodRecorded ? valid(day.consumedCalories()) : null;
                point.carbohydrate = point.foodRecorded ? valid(day.carbohydrate()) : null;
                point.protein = point.foodRecorded ? valid(day.protein()) : null;
                point.fat = point.foodRecorded ? valid(day.fat()) : null;
                point.burned = point.exerciseRecorded ? valid(day.burnedCalories()) : null;
                verified.put(day.date(), point);
            }
            daily.putAll(verified);
            targets = targets(result.profile());
            graphRange = selected;
            if (selected.days() == 1) nutritionDate = selected.start;
            actualHealthRead = true;
        }

        private void dailyRecord(DailyRecordToolResult result) {
            if (result == null || result.date() == null || result.foodRecordCount() < 0
                    || result.exerciseRecordCount() < 0 || result.nutrition() == null || result.exercise() == null) return;
            Point point = daily.computeIfAbsent(result.date(), ignored -> new Point());
            point.foodRecorded = result.foodRecordCount() > 0;
            point.consumed = point.foodRecorded ? valid(result.nutrition().totalCalories()) : null;
            point.carbohydrate = point.foodRecorded ? valid(result.nutrition().carbohydrate()) : null;
            point.protein = point.foodRecorded ? valid(result.nutrition().protein()) : null;
            point.fat = point.foodRecorded ? valid(result.nutrition().fat()) : null;
            point.exerciseRecorded = result.exerciseRecordCount() > 0;
            point.burned = point.exerciseRecorded ? valid(result.exercise().totalCaloriesBurned()) : null;
            nutritionDate = result.date();
            actualHealthRead = true;
            if (daily.size() > 93) daily.pollFirstEntry();
        }

        private void foodRecords(FoodRecordsToolResult result) {
            Range range = result == null ? null : range(result.startDate(), result.endDate());
            if (range == null || result.recordCount() < 0 || result.returnedCount() < 0
                    || result.records().size() != result.returnedCount() || result.returnedCount() > result.recordCount()) return;
            actualHealthRead = true;
            if (result.truncated() || result.recordCount() != result.returnedCount()) {
                range.start.datesUntil(range.end.plusDays(1)).forEach(day -> {
                    Point point = daily.get(day);
                    if (point != null) {
                        point.foodRecorded = false;
                        point.consumed = point.carbohydrate = point.protein = point.fat = null;
                    }
                });
                return;
            }
            Map<LocalDate, List<FoodRecordsToolResult.FoodFact>> byDate = new TreeMap<>();
            for (FoodRecordsToolResult.FoodFact record : result.records()) {
                if (record == null || !range.contains(record.date())) return;
                byDate.computeIfAbsent(record.date(), ignored -> new ArrayList<>()).add(record);
            }
            graphRange = range;
            range.start.datesUntil(range.end.plusDays(1)).forEach(day -> {
                Point point = daily.computeIfAbsent(day, ignored -> new Point());
                List<FoodRecordsToolResult.FoodFact> rows = byDate.getOrDefault(day, List.of());
                point.foodRecorded = !rows.isEmpty();
                point.consumed = total(rows.stream().map(row -> valid(row.calories())).toList());
                point.carbohydrate = total(rows.stream().map(row -> valid(row.carbohydrate())).toList());
                point.protein = total(rows.stream().map(row -> valid(row.protein())).toList());
                point.fat = total(rows.stream().map(row -> valid(row.fat())).toList());
            });
            if (range.days() == 1) nutritionDate = range.start;
            else loadExerciseRange(range);
        }

        private void exerciseRecords(ExerciseRecordsToolResult result) {
            Range range = result == null ? null : range(result.startDate(), result.endDate());
            if (range == null || result.recordCount() < 0 || result.returnedCount() < 0
                    || result.records().size() != result.returnedCount() || result.returnedCount() > result.recordCount()) return;
            actualHealthRead = true;
            if (result.truncated() || result.recordCount() != result.returnedCount()) {
                range.start.datesUntil(range.end.plusDays(1)).forEach(day -> {
                    Point point = daily.get(day);
                    if (point != null) {
                        point.exerciseRecorded = false;
                        point.burned = null;
                    }
                });
                return;
            }
            Map<LocalDate, List<ExerciseRecordsToolResult.ExerciseFact>> byDate = new TreeMap<>();
            for (ExerciseRecordsToolResult.ExerciseFact record : result.records()) {
                if (record == null || !range.contains(record.date())) return;
                byDate.computeIfAbsent(record.date(), ignored -> new ArrayList<>()).add(record);
            }
            graphRange = range;
            range.start.datesUntil(range.end.plusDays(1)).forEach(day -> {
                Point point = daily.computeIfAbsent(day, ignored -> new Point());
                List<ExerciseRecordsToolResult.ExerciseFact> rows = byDate.getOrDefault(day, List.of());
                point.exerciseRecorded = !rows.isEmpty();
                point.burned = total(rows.stream().map(row -> valid(row.caloriesBurned())).toList());
            });
        }

        private void summary(HealthSummaryToolResult result) {
            if (result == null || result.period() == null) return;
            Range range = range(result.period().startDate(), result.period().endDate());
            if (range == null || memberId == null || memberId <= 0) return;
            actualHealthRead = true;
            String key = range.start + ":" + range.end;
            if (!loadedSummaryRanges.add(key) || loadedSummaryRanges.size() > 2) return;
            // Summary totals cannot reveal missing dates. Load exact same-member dated facts, not rolling context.
            AiChatToolDateRangeRequest request = new AiChatToolDateRangeRequest(range.start.toString(), range.end.toString());
            try { foodRecords(healthData.getFoodRecords(memberId, request)); }
            catch (RuntimeException unavailable) { /* Keep the answer; omit unavailable chart values. */ }
            loadExerciseRange(range);
        }

        private void loadExerciseRange(Range range) {
            if (memberId == null || memberId <= 0) return;
            String key = range.start + ":" + range.end;
            if (!loadedExerciseRanges.add(key) || loadedExerciseRanges.size() > 2) return;
            // FOOD tools already authorize daily/summary energy facts; this bounded chart read adds no model tool or write.
            var request = new AiChatToolDateRangeRequest(range.start.toString(), range.end.toString());
            try { exerciseRecords(healthData.getExerciseRecords(memberId, request)); }
            catch (RuntimeException unavailable) { /* Missing reads never become zero consumption/activity. */ }
        }
    }

    private static final class Point {
        private boolean foodRecorded, exerciseRecorded;
        private Double consumed, burned, carbohydrate, protein, fat;
        private Nutrition nutrition() { return new Nutrition(consumed, carbohydrate, protein, fat); }
        private EnergyPoint response(LocalDate date) {
            return new EnergyPoint(date.toString(), consumed, burned, carbohydrate, protein, fat, foodRecorded, exerciseRecorded);
        }
    }

    private record Range(LocalDate start, LocalDate end) {
        private long days() { return ChronoUnit.DAYS.between(start, end) + 1; }
        private boolean contains(LocalDate day) { return day != null && !day.isBefore(start) && !day.isAfter(end); }
    }

    private static Range range(LocalDate start, LocalDate end) {
        if (start == null || end == null || end.isBefore(start) || ChronoUnit.DAYS.between(start, end) >= MAX_GRAPH_DAYS) return null;
        return new Range(start, end);
    }

    private static Nutrition targets(AiHealthContext.ProfileContext profile) {
        if (profile == null || !profile.profileCompleted() || profile.dailyCalorieGoal() == null
                || profile.dailyCalorieGoal() <= 0 || profile.dailyCalorieGoal() > 10_000) return null;
        BigDecimal calories = BigDecimal.valueOf(profile.dailyCalorieGoal());
        return new Nutrition(calories.doubleValue(), calories.multiply(new BigDecimal("0.50")).divide(BigDecimal.valueOf(4), 1, RoundingMode.HALF_UP).doubleValue(),
                calories.multiply(new BigDecimal("0.20")).divide(BigDecimal.valueOf(4), 1, RoundingMode.HALF_UP).doubleValue(),
                calories.multiply(new BigDecimal("0.30")).divide(BigDecimal.valueOf(9), 1, RoundingMode.HALF_UP).doubleValue());
    }

    private static Nutrition unknownNutrition() { return new Nutrition(null, null, null, null); }
    private static boolean positive(BigDecimal value) { return value != null && value.signum() > 0; }
    private static boolean validValue(Double value) { return value != null && Double.isFinite(value) && value >= 0 && value <= 10_000_000; }
    private static Double valid(Number value) {
        return value != null && validValue(value.doubleValue()) ? value.doubleValue() : null;
    }
    private static Double total(List<Double> values) {
        if (values.isEmpty() || values.stream().anyMatch(Objects::isNull)) return null;
        return valid(values.stream().mapToDouble(Double::doubleValue).sum());
    }
    private static Double scale(BigDecimal value, BigDecimal amount, BigDecimal baseAmount) {
        // Match FoodNutritionCalculationService's exact preview calculation (recorded kcal is later rounded to an integer).
        return value == null ? null : valid(value.multiply(amount).divide(baseAmount, 2, RoundingMode.HALF_UP));
    }
    private static String cleanReason(String value) {
        if (value == null || value.isBlank()) return "식사 후보예요. 분량을 확인하고 선택해 주세요.";
        String clean = value.replaceAll("[\\p{Cntrl}<>#*`\\[\\]]", " ").replaceAll("\\s+", " ").strip();
        return clean.isBlank() ? "식사 후보예요. 분량을 확인하고 선택해 주세요." : clean.substring(0, Math.min(clean.length(), 200));
    }
}
