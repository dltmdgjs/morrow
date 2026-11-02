package com.example.myserver.service.places;

import com.example.myserver.dto.places.NearbyRecommendationsResponse.Personalization;
import com.example.myserver.dto.places.NearbyRecommendationsResponse.Recent;
import com.example.myserver.dto.places.NearbyRecommendationsResponse.Today;
import com.example.myserver.dto.places.NearbyRecommendationsResponse.DailyTargets;
import com.example.myserver.dto.places.NearbyRecommendationsResponse.DiningRecordContext;
import com.example.myserver.dto.places.NearbyRecommendationsResponse.ExerciseObservation;
import com.example.myserver.dto.places.NearbyRecommendationsResponse.FoodObservation;
import com.example.myserver.dto.places.NearbyRecommendationsResponse.MealTotals;
import com.example.myserver.dto.places.NearbyRecommendationsResponse.PreviousDayContext;
import com.example.myserver.repository.ExerciseRecordRepository;
import com.example.myserver.repository.FoodRecordRepository;
import com.example.myserver.repository.WeightRecordRepository;
import com.example.myserver.service.MemberService;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.data.domain.PageRequest;

/** Local-only snapshot; no location parameter and no provider/LLM dependency. */
@Service
public class PersonalDiningContextService {
    static final int MAX_DINING_FOOD_DETAILS = 20;
    static final int MAX_DINING_EXERCISE_DETAILS = 12;
    static final int MAX_PREVIOUS_DAY_DETAILS = 4;
    private static final int MAX_DINING_NAME_CODE_POINTS = 80;
    private final MemberService members;
    private final FoodRecordRepository foods;
    private final ExerciseRecordRepository exercises;
    private final WeightRecordRepository weights;
    private final Clock clock;

    public PersonalDiningContextService(MemberService members, FoodRecordRepository foods,
            ExerciseRecordRepository exercises, WeightRecordRepository weights, Clock clock) {
        this.members = members; this.foods = foods; this.exercises = exercises; this.weights = weights; this.clock = clock;
    }

    @Transactional(readOnly = true)
    public Personalization create(Long memberId) {
        var member = members.require(memberId);
        LocalDate today = LocalDate.now(clock), start = today.minusDays(6);
        // Aggregation produces at most seven rows, not an unbounded list of food/exercise entities.
        // SQL SUM ignores null rows. Completeness counts keep a partial day from masquerading as a full total.
        var foodDays = foods.aggregateAnalysisDays(memberId, start, today);
        var exerciseDays = exercises.aggregateDays(memberId, start, today);
        var todayFood = foodDays.stream().filter(day -> day.getDate().equals(today)).findFirst().orElse(null);
        var todayExercise = exerciseDays.stream().filter(day -> day.getDate().equals(today)).findFirst().orElse(null);
        var latest = weights.findFirstByMemberIdAndDateLessThanEqualOrderByDateDesc(memberId, today).orElse(null);
        Integer goal = member.isProfileCompleted() && member.getDailyCalorieGoal() != null && member.getDailyCalorieGoal() > 0
                ? member.getDailyCalorieGoal() : null;
        String status = goal == null ? "NO_GOAL" : goal < 1200 || goal > 5000 || member.getAge() == null
                || member.getAge() < 18 || member.getAge() > 78 ? "GOAL_REVIEW_REQUIRED" : "READY";
        Today observed = new Today(todayFood != null, todayFood == null ? 0 : (int) Math.min(Integer.MAX_VALUE, todayFood.getRecordCount()),
                todayFood == null ? null : complete(todayFood.getRecordCount(), todayFood.getCaloriesCount(), todayFood.getCalories()),
                todayFood == null ? null : complete(todayFood.getRecordCount(), todayFood.getCarbohydrateCount(), todayFood.getCarbohydrate()),
                todayFood == null ? null : complete(todayFood.getRecordCount(), todayFood.getProteinCount(), todayFood.getProtein()),
                todayFood == null ? null : complete(todayFood.getRecordCount(), todayFood.getFatCount(), todayFood.getFat()),
                todayExercise != null, todayExercise == null ? null : todayExercise.getMinutes());
        Recent recent = new Recent(start, today, 7, foodDays.size(),
                average(foodDays, row -> {
                    Long calories = complete(row.getRecordCount(), row.getCaloriesCount(), row.getCalories());
                    return calories == null ? null : BigDecimal.valueOf(calories);
                }),
                average(foodDays, row -> complete(row.getRecordCount(), row.getCarbohydrateCount(), row.getCarbohydrate())),
                average(foodDays, row -> complete(row.getRecordCount(), row.getProteinCount(), row.getProtein())),
                average(foodDays, row -> complete(row.getRecordCount(), row.getFatCount(), row.getFat())), exerciseDays.size(),
                exerciseDays.stream().mapToLong(ExerciseRecordRepository.DailyTotals::getMinutes).sum());
        String proteinBasis = positiveMacroEnergy(observed.carbohydrate(), observed.protein(), observed.fat()) ? "TODAY_RECORDS"
                : foodDays.size() >= 3 && positiveMacroEnergy(recent.averageCarbohydratePerRecordedDay(), recent.averageProteinPerRecordedDay(), recent.averageFatPerRecordedDay())
                ? "RECENT_RECORDED_DAYS" : "NONE";
        List<String> guidance = new ArrayList<>();
        if (goal == null) guidance.add("일일 목표를 설정하면 메뉴 비교에 참고할 수 있어요.");
        else if (!"READY".equals(status)) guidance.add("저장 목표는 " + goal + " kcal예요. 자동 메뉴 비교 전에 목표를 확인해 주세요.");
        else guidance.add("저장한 일일 목표는 " + goal + " kcal예요.");
        if (observed.foodRecorded()) {
            String action = goal != null && observed.calories() != null && observed.calories() >= goal ? "목표에 도달했어도 자동으로 끼니를 거르는 기준은 아니에요."
                    : "TODAY_RECORDS".equals(proteinBasis) && belowProteinReference(observed.carbohydrate(), observed.protein(), observed.fat())
                    ? "확인된 메뉴의 단백질 정보도 비교해 보세요." : "메뉴의 제공량과 구성을 함께 확인해 보세요.";
            String calories = observed.calories() == null ? "오늘 음식 " + observed.foodRecordCount() + "건 기록 · 열량 미확인"
                    : "오늘 기록 " + observed.calories() + " kcal";
            String protein = observed.protein() == null ? " · 단백질 미확인" : " · 단백질 " + observed.protein().stripTrailingZeros().toPlainString() + " g";
            guidance.add(calories + protein + ". " + action);
        } else guidance.add("오늘 음식 기록이 없어요. 메뉴를 고를 때 구성과 1인분 제공량부터 확인해 보세요.");
        if (!foodDays.isEmpty()) guidance.add("최근 7일 중 " + foodDays.size() + "일 기록 · "
                + (recent.averageCaloriesPerRecordedDay() == null ? "열량 정보가 일부 확인되지 않아 평균 열량은 계산하지 않았어요."
                : "기록한 날 평균 " + recent.averageCaloriesPerRecordedDay().stripTrailingZeros().toPlainString() + " kcal예요.")
                + ("RECENT_RECORDED_DAYS".equals(proteinBasis) && belowProteinReference(recent.averageCarbohydratePerRecordedDay(), recent.averageProteinPerRecordedDay(), recent.averageFatPerRecordedDay())
                ? " 확인된 메뉴의 단백질 정보도 비교해 보세요." : ""));
        List<String> activityAndWeight = new ArrayList<>();
        if (!exerciseDays.isEmpty()) activityAndWeight.add("최근 7일 운동 " + exerciseDays.size() + "일·" + recent.exerciseMinutes() + "분");
        if (latest != null) activityAndWeight.add("체중 " + latest.getWeight().stripTrailingZeros().toPlainString() + " kg(" + latest.getDate() + ")");
        if (!activityAndWeight.isEmpty()) guidance.add(String.join(" · ", activityAndWeight));
        return new Personalization(status, today, goal, latest == null ? null : latest.getWeight(), latest == null ? null : latest.getDate(),
                member.isProfileCompleted() ? member.getGoalWeight() : null, observed, recent, proteinBasis,
                List.copyOf(guidance), List.of("기록은 부분적일 수 있어요. 무기록은 섭취 0이 아니며, 기록량·목표 체중만으로 부족 여부나 남은 식사 허용량을 정하지 않아요.",
                "일일 목표의 1/3과 탄수화물·단백질·지방 에너지 50:20:30은 비교용 제품 가정이지 개인별 식사 처방이 아니에요. 목표 초과 시 끼니 생략을 권하거나 운동 열량을 목표에 더하지 않아요.",
                "알레르기·질환·임신·수유 등에 맞는 안전한 메뉴인지 판단하지 않아요. 필요한 경우 식당과 전문가에게 확인해 주세요."));
    }

    /** Same bounded snapshot with no legacy one-third/macro-ratio comparison guidance. */
    @Transactional(readOnly = true)
    public Personalization createForMenuDiscovery(Long memberId) {
        Personalization snapshot = create(memberId);
        List<String> guidance = new ArrayList<>();
        if (snapshot.dailyCalorieGoal() != null) guidance.add("저장한 하루 목표는 " + snapshot.dailyCalorieGoal() + " kcal예요.");
        guidance.add(snapshot.today().foodRecorded() ? "오늘 입력한 음식 기록과 확인된 메뉴를 따로 비교할 수 있어요."
                : "오늘 음식 기록이 없어요. 실제 섭취량을 0으로 계산하지 않아요.");
        if (snapshot.recent().foodRecordedDays() > 0)
            guidance.add("최근 7일 중 " + snapshot.recent().foodRecordedDays() + "일의 기록이 있어요. 무기록일은 평균에서 제외해요.");
        return new Personalization(snapshot.status(), snapshot.asOfDate(), snapshot.dailyCalorieGoal(), snapshot.latestWeight(),
                snapshot.latestWeightDate(), snapshot.goalWeight(), snapshot.today(), snapshot.recent(), snapshot.proteinComparisonBasis(),
                List.copyOf(guidance), List.of("입력한 기록은 부분적일 수 있어요. 목표를 끼니 생략이나 남은 식사 허용량으로 사용하지 않아요.",
                "식당 검색 순서는 건강 적합도 순위가 아니에요. 메뉴 비교는 공개 정보와 기록을 함께 참고하는 별도 선택 기능이에요.",
                "미공개 분량·영양·재료는 추정하지 않으며 알레르기나 질환에 맞는 메뉴인지 판단하지 않아요."),
                diningRecords(memberId, snapshot));
    }

    private DiningRecordContext diningRecords(Long memberId, Personalization snapshot) {
        LocalDate today = snapshot.asOfDate(), start = today.minusDays(6);
        // Scalar projections plus a page cap avoid loading unbounded entities or lazy member/master graphs.
        var foodRows = foods.findDiningObservations(memberId, start, today,
                PageRequest.of(0, MAX_DINING_FOOD_DETAILS + 1));
        var exerciseRows = exercises.findDiningObservations(memberId, start, today,
                PageRequest.of(0, MAX_DINING_EXERCISE_DETAILS + 1));
        long foodCount = foods.countByMemberIdAndDateBetween(memberId, start, today);
        long exerciseCount = exercises.countByMemberIdAndDateBetween(memberId, start, today);
        List<FoodObservation> foodDetails = foodRows.stream().limit(MAX_DINING_FOOD_DETAILS)
                .map(row -> new FoodObservation((int) ChronoUnit.DAYS.between(row.getDate(), today),
                        row.getMealType() == null ? null : row.getMealType().name(), boundedName(row.getFoodName()))).toList();
        List<ExerciseObservation> exerciseDetails = exerciseRows.stream().limit(MAX_DINING_EXERCISE_DETAILS)
                .map(row -> new ExerciseObservation((int) ChronoUnit.DAYS.between(row.getDate(), today),
                        boundedName(row.getExerciseName()), row.getDurationMinutes(), row.getCaloriesBurned(),
                        row.getCategory() == null ? null : row.getCategory().name())).toList();
        List<MealTotals> mealTotals = foods.aggregateDiningMeals(memberId, today).stream()
                .map(row -> new MealTotals(row.getMealType().name(), row.getRecordCount(),
                        row.getCaloriesCount() == row.getRecordCount() ? row.getCalories() : null,
                        row.getCarbohydrateCount() == row.getRecordCount() ? row.getCarbohydrate() : null,
                        row.getProteinCount() == row.getRecordCount() ? row.getProtein() : null,
                        row.getFatCount() == row.getRecordCount() ? row.getFat() : null)).toList();
        return new DiningRecordContext(planningTargets(snapshot), foodDetails, foodCount,
                foodRows.size() > MAX_DINING_FOOD_DETAILS || foodCount > foodDetails.size(),
                exerciseDetails, exerciseCount,
                exerciseRows.size() > MAX_DINING_EXERCISE_DETAILS || exerciseCount > exerciseDetails.size(), mealTotals,
                previousDay(memberId, today));
    }

    private PreviousDayContext previousDay(Long memberId, LocalDate today) {
        LocalDate yesterday = today.minusDays(1);
        var foodDay = foods.aggregateAnalysisDays(memberId, yesterday, yesterday).stream()
                .filter(row -> yesterday.equals(row.getDate())).findFirst().orElse(null);
        var exerciseDay = exercises.aggregateAnalysisDays(memberId, yesterday, yesterday).stream()
                .filter(row -> yesterday.equals(row.getDate())).findFirst().orElse(null);
        // Yesterday gets its own bounded queries: today's many records must not hide yesterday's observations.
        var foodRows = foods.findDiningObservations(memberId, yesterday, yesterday,
                PageRequest.of(0, MAX_PREVIOUS_DAY_DETAILS + 1));
        var exerciseRows = exercises.findDiningObservations(memberId, yesterday, yesterday,
                PageRequest.of(0, MAX_PREVIOUS_DAY_DETAILS + 1));
        List<FoodObservation> foodDetails = foodRows.stream().filter(row -> yesterday.equals(row.getDate()))
                .limit(MAX_PREVIOUS_DAY_DETAILS)
                .map(row -> new FoodObservation(1, row.getMealType() == null ? null : row.getMealType().name(),
                        boundedName(row.getFoodName()))).toList();
        List<ExerciseObservation> exerciseDetails = exerciseRows.stream().filter(row -> yesterday.equals(row.getDate()))
                .limit(MAX_PREVIOUS_DAY_DETAILS)
                .map(row -> new ExerciseObservation(1, boundedName(row.getExerciseName()), row.getDurationMinutes(),
                        row.getCaloriesBurned(), row.getCategory() == null ? null : row.getCategory().name())).toList();
        long foodCount = foodDay == null ? 0 : foodDay.getRecordCount();
        long exerciseCount = exerciseDay == null ? 0 : exerciseDay.getRecordCount();
        return new PreviousDayContext(foodCount > 0, foodCount,
                foodDay == null ? null : complete(foodCount, foodDay.getCaloriesCount(), foodDay.getCalories()),
                foodDay == null ? null : complete(foodCount, foodDay.getCarbohydrateCount(), foodDay.getCarbohydrate()),
                foodDay == null ? null : complete(foodCount, foodDay.getProteinCount(), foodDay.getProtein()),
                foodDay == null ? null : complete(foodCount, foodDay.getFatCount(), foodDay.getFat()),
                exerciseCount > 0, exerciseCount,
                exerciseDay == null ? null : complete(exerciseCount, exerciseDay.getMinutesCount(), exerciseDay.getMinutes()),
                exerciseDay == null ? null : complete(exerciseCount, exerciseDay.getCaloriesBurnedCount(), exerciseDay.getCaloriesBurned()),
                foodDetails, foodRows.size() > MAX_PREVIOUS_DAY_DETAILS || foodCount > foodDetails.size(),
                exerciseDetails, exerciseRows.size() > MAX_PREVIOUS_DAY_DETAILS || exerciseCount > exerciseDetails.size());
    }

    private static DailyTargets planningTargets(Personalization snapshot) {
        Integer calories = snapshot.dailyCalorieGoal();
        if (!"READY".equals(snapshot.status()) || calories == null || calories < 1200 || calories > 5000) return null;
        // Preserve the saved goal (including manually edited goals), not a recalculated profile goal.
        // Same plan-only split/rounding as GoalPlanningService and ChatPresentationAssembler.
        return new DailyTargets("SAVED_CALORIE_GOAL_PLAN", calories, planGrams(calories, "0.50", 4),
                planGrams(calories, "0.20", 4), planGrams(calories, "0.30", 9));
    }

    private static BigDecimal planGrams(int calories, String share, int caloriesPerGram) {
        return BigDecimal.valueOf(calories).multiply(new BigDecimal(share))
                .divide(BigDecimal.valueOf(caloriesPerGram), 1, RoundingMode.HALF_UP);
    }

    private static String boundedName(String name) {
        if (name == null) return null;
        String clean = name.replaceAll("[\\p{Cc}\\p{Cf}]", " ").strip();
        return clean.codePointCount(0, clean.length()) <= MAX_DINING_NAME_CODE_POINTS ? clean
                : clean.substring(0, clean.offsetByCodePoints(0, MAX_DINING_NAME_CODE_POINTS));
    }

    static boolean positiveMacroEnergy(BigDecimal carbohydrate, BigDecimal protein, BigDecimal fat) {
        return carbohydrate != null && protein != null && fat != null && carbohydrate.signum() >= 0 && protein.signum() >= 0 && fat.signum() >= 0
                && carbohydrate.add(protein).multiply(new BigDecimal("4")).add(fat.multiply(new BigDecimal("9"))).signum() > 0;
    }

    private static boolean belowProteinReference(BigDecimal carbohydrate, BigDecimal protein, BigDecimal fat) {
        return positiveMacroEnergy(carbohydrate, protein, fat) && protein.multiply(new BigDecimal("4"))
                .compareTo(carbohydrate.add(protein).multiply(new BigDecimal("4")).add(fat.multiply(new BigDecimal("9"))).multiply(new BigDecimal("0.20"))) < 0;
    }

    private static <T> T complete(long recordCount, long knownCount, T value) {
        return recordCount > 0 && knownCount == recordCount ? value : null;
    }

    private static <T> BigDecimal average(List<T> rows, Function<T, BigDecimal> value) {
        if (rows.isEmpty() || rows.stream().anyMatch(row -> value.apply(row) == null)) return null;
        return rows.stream().map(value).reduce(BigDecimal.ZERO, BigDecimal::add).divide(BigDecimal.valueOf(rows.size()), 1, RoundingMode.HALF_UP);
    }
}
