package com.daniel.health.morrow;

import android.os.SystemClock;
import com.daniel.health.morrow.remote.ApiError;
import com.daniel.health.morrow.remote.HealthGateway;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.Normalizer;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.Collections;
import java.util.HashSet;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;

/**
 * Test-only, read-only evidence reducer for a live dining result. Raw profile and record values
 * remain in memory and are reduced to closed evidence IDs, counts and booleans before reporting.
 */
final class LiveDiningPersonalizationEvidence {
    private static final long WAIT_MS = 15_000;
    private static final Set<String> EVIDENCE_IDS = Set.of("SAVED_GOAL", "WEIGHT_LOSS_GOAL",
            "WEIGHT_GAIN_GOAL", "WEIGHT_MAINTAIN_GOAL", "TODAY_FOOD", "RECENT_FOOD",
            "TODAY_EXERCISE", "RECENT_EXERCISE", "C_GOAL", "C_TODAY", "C_RECENT",
            "C_COMPOSITION", "C_FOODS", "C_EXERCISES", "C_WEIGHT_GOAL", "C_PROTEIN_PLAN", "C_PREVIOUS_DAY", "PREVIOUS_DAY");
    private static final Set<String> GOAL_IDS = Set.of("SAVED_GOAL", "WEIGHT_LOSS_GOAL",
            "WEIGHT_GAIN_GOAL", "WEIGHT_MAINTAIN_GOAL", "C_GOAL", "C_WEIGHT_GOAL", "C_PROTEIN_PLAN");
    private static final Set<String> FOOD_IDS = Set.of("TODAY_FOOD", "RECENT_FOOD", "C_TODAY",
            "C_RECENT", "C_COMPOSITION", "C_FOODS");
    private static final Set<String> EXERCISE_IDS = Set.of("TODAY_EXERCISE", "RECENT_EXERCISE", "C_EXERCISES");
    private static final Map<String, String> FOCUS_LINES = Map.of(
            "확인된 메뉴명과 기록을 참고한 선택지예요. 영양 수치를 비교한 결과는 아니에요.", "MENU_NAME",
            "최근 기록한 음식과 확인된 메뉴명을 함께 살펴본 선택지예요. 영양 수치를 비교한 결과는 아니에요.", "MENU_VARIETY",
            "오늘 운동 기록과 확인된 메뉴명을 함께 참고한 선택지예요. 영양 수치를 비교한 결과는 아니에요.", "EXERCISE_MEAL",
            "공개 열량과 기록을 함께 살펴볼 메뉴로 골랐어요.", "CALORIES",
            "공개 단백질 정보와 기록을 함께 살펴볼 메뉴로 골랐어요.", "PROTEIN",
            "공개 영양 구성과 기록을 함께 살펴볼 메뉴로 골랐어요.", "COMPOSITION",
            "확인된 메뉴 정보와 기록을 함께 살펴볼 선택지예요.", "INFORMATION");

    private final LocalDate day;
    private final Integer goal;
    private final String expectedStatus;
    private final BigDecimal latestWeight, goalWeight;
    private final FoodSummary food;
    private final ExerciseSummary exercise;
    private final Map<String, String> mealEvidence, menuEvidence;
    private final List<FoodRow> foodRows;
    private final List<ExerciseRow> exerciseRows;

    private LiveDiningPersonalizationEvidence(LocalDate day, Integer goal, String expectedStatus,
            BigDecimal latestWeight, BigDecimal goalWeight, FoodSummary food, ExerciseSummary exercise,
            Map<String, String> mealEvidence, Map<String, String> menuEvidence,
            List<FoodRow> foodRows, List<ExerciseRow> exerciseRows) {
        this.day = day; this.goal = goal; this.expectedStatus = expectedStatus;
        this.latestWeight = latestWeight; this.goalWeight = goalWeight;
        this.food = food; this.exercise = exercise;
        this.mealEvidence = Collections.unmodifiableMap(new LinkedHashMap<>(mealEvidence));
        this.menuEvidence = Collections.unmodifiableMap(new LinkedHashMap<>(menuEvidence));
        this.foodRows = Collections.unmodifiableList(new ArrayList<>(foodRows));
        this.exerciseRows = Collections.unmodifiableList(new ArrayList<>(exerciseRows));
    }

    /** Exactly three read-only requests: member profile, seven-day foods and seven-day exercises. */
    static LiveDiningPersonalizationEvidence capture(HealthGateway api) throws Exception {
        if (api == null) throw new AssertionError("Read-only evidence capture requires the existing gateway");
        LocalDate end = LocalDate.now(ZoneId.of("Asia/Seoul")), start = end.minusDays(6);
        JsonObject profile = awaitObject(callback -> api.member(callback));
        JsonArray foods = awaitArray(callback -> api.foods(start, end, callback));
        JsonArray exercises = awaitArray(callback -> api.exercises(start, end, callback));
        return from(end, profile, foods, exercises);
    }

    /** Package-private synthetic boundary; it performs no API, DB, provider, GPS or app call. */
    static LiveDiningPersonalizationEvidence from(LocalDate day, JsonObject profile,
            JsonArray foods, JsonArray exercises) {
        try {
            if (day == null || profile == null || foods == null || exercises == null)
                throw new IllegalArgumentException();
            boolean completed = bool(profile, "profileCompleted");
            Integer suppliedGoal = integer(profile, "dailyCalorieGoal", true);
            Integer goal = completed && suppliedGoal != null && suppliedGoal > 0 ? suppliedGoal : null;
            Integer age = integer(profile, "age", true);
            String status = goal == null ? "NO_GOAL" : goal < 1200 || goal > 5000 || age == null
                    || age < 18 || age > 78 ? "GOAL_REVIEW_REQUIRED" : "READY";
            BigDecimal latest = decimal(profile, "currentWeight", true);
            BigDecimal target = completed ? decimal(profile, "goalWeight", true) : null;
            List<FoodRow> foodRows = foodRows(foods, day.minusDays(6), day);
            List<ExerciseRow> exerciseRows = exerciseRows(exercises, day.minusDays(6), day);
            FoodSummary food = FoodSummary.of(foodRows, day);
            ExerciseSummary exercise = ExerciseSummary.of(exerciseRows, day);
            Map<String, String> meal = mealEvidence(goal, latest, target, food, exercise, foodRows, exerciseRows);
            Map<String, String> menu = menuEvidence(goal, latest, target, food, foodRows, exerciseRows);
            String previousDay = previousDayEvidence(day, foodRows, exerciseRows);
            if (previousDay != null) { meal.put("PREVIOUS_DAY", previousDay); menu.put("C_PREVIOUS_DAY", previousDay); }
            if ("READY".equals(status)) {
                BigDecimal proteinPlan = BigDecimal.valueOf(goal).multiply(new BigDecimal("0.20"))
                        .divide(new BigDecimal("4"), 1, RoundingMode.HALF_UP);
                menu.put("C_PROTEIN_PLAN", "앱의 하루 단백질 목표는 " + plain(proteinPlan)
                        + " g이에요. 저장한 열량 목표에서 배분한 참고값이며 의학적 필요량은 아니에요.");
            }
            return new LiveDiningPersonalizationEvidence(day, goal, status, latest, target, food, exercise,
                    meal, menu, foodRows, exerciseRows);
        } catch (RuntimeException invalid) {
            throw new AssertionError("Read-only profile or record response was invalid");
        }
    }

    JsonObject observe(NearbyRestaurantsActivity.PlacesResult result) {
        NearbyRestaurantsActivity.Personalization actual = result == null ? null : result.personalization;
        boolean status = actual != null && expectedStatus.equals(actual.status);
        boolean date = actual != null && day.toString().equals(actual.asOfDate)
                && day.minusDays(6).toString().equals(actual.recent.startDate)
                && day.toString().equals(actual.recent.endDate) && same(BigDecimal.valueOf(7), actual.recent.days);
        boolean savedGoal = actual != null && same(goal == null ? null : BigDecimal.valueOf(goal), actual.dailyCalorieGoal);
        boolean weights = actual != null && same(latestWeight, actual.latestWeight) && same(goalWeight, actual.goalWeight);
        boolean todayFood = actual != null && food.todayRecorded == Boolean.TRUE.equals(actual.today.foodRecorded)
                && same(BigDecimal.valueOf(food.todayCount), actual.today.foodRecordCount)
                && same(food.todayCalories, actual.today.calories) && same(food.todayCarb, actual.today.carbohydrate)
                && same(food.todayProtein, actual.today.protein) && same(food.todayFat, actual.today.fat);
        boolean recentFood = actual != null && same(BigDecimal.valueOf(food.recordedDays), actual.recent.foodRecordedDays)
                && same(food.averageCalories, actual.recent.averageCalories)
                && same(food.averageCarb, actual.recent.averageCarbohydrate)
                && same(food.averageProtein, actual.recent.averageProtein)
                && same(food.averageFat, actual.recent.averageFat);
        boolean todayExercise = actual != null && exercise.todayRecorded == Boolean.TRUE.equals(actual.today.exerciseRecorded)
                && same(exercise.todayMinutes, actual.today.exerciseMinutes);
        boolean recentExercise = actual != null && same(BigDecimal.valueOf(exercise.recordedDays), actual.recent.exerciseRecordedDays)
                && same(exercise.recordedDays == 0 ? null : exercise.totalMinutes, actual.recent.exerciseMinutes);
        boolean matches = status && date && savedGoal && weights && todayFood && recentFood && todayExercise && recentExercise;

        Selected selected = matches ? selected(result) : new Selected();
        JsonObject report = new JsonObject();
        report.addProperty("captureMode", "THREE_READ_ONLY_GETS_IN_MEMORY");
        report.addProperty("readOnlyRequestCount", 3);
        report.addProperty("healthRecordWriteCount", 0);
        report.addProperty("personalizationStatusMatches", status);
        report.addProperty("asOfDateMatches", date);
        report.addProperty("savedGoalMatches", savedGoal);
        report.addProperty("weightGoalDirectionMatches", weights);
        report.addProperty("todayFoodAggregateMatches", todayFood);
        report.addProperty("recentFoodAggregateMatches", recentFood);
        report.addProperty("todayExerciseAggregateMatches", todayExercise);
        report.addProperty("recentExerciseAggregateMatches", recentExercise);
        report.addProperty("savedGoalAndAggregatesMatch", matches);
        report.addProperty("mealGuidanceStatus", safeStatus(result == null ? null : result.mealGuidance.status));
        report.addProperty("menuPersonalizationStatus", safeStatus(result == null ? null : result.menuPersonalization.status));
        report.addProperty("proofLevel", !matches ? "CONTEXT_MISMATCH" : selected.unresolved
                ? "PARTIAL_EXACT_EVIDENCE_MATCH" : selected.all().isEmpty()
                ? "CONTEXT_MATCH_NO_SELECTED_EVIDENCE" : "EXACT_SELECTED_EVIDENCE_MATCH");
        report.addProperty("unresolvedReasonMapping", selected.unresolved);
        report.add("menuFocusTypes", strings(selected.focus));
        report.add("goalEvidence", evidence(!matches ? "UNDETERMINED" : goal == null ? "NO_SAVED_GOAL" : "AVAILABLE",
                goal == null ? "NOT_APPLICABLE_NO_SAVED_GOAL" : matches ? "MATCHED" : "MISMATCH", selected, GOAL_IDS));
        report.add("foodEvidence", evidence(!matches ? "UNDETERMINED" : food.recordedDays == 0 ? "NO_RECORDS"
                        : food.todayRecorded ? "TODAY_AND_RECENT_RECORDS" : "RECENT_RECORDS_ONLY",
                food.recordedDays == 0 ? "NOT_APPLICABLE_NO_RECORDS" : matches ? "MATCHED" : "MISMATCH", selected, FOOD_IDS));
        report.add("exerciseEvidence", evidence(!matches ? "UNDETERMINED" : exercise.recordedDays == 0 ? "NO_RECORDS"
                        : exercise.todayRecorded ? "TODAY_AND_RECENT_RECORDS" : "RECENT_RECORDS_ONLY",
                exercise.recordedDays == 0 ? "NOT_APPLICABLE_NO_RECORDS" : matches ? "MATCHED" : "MISMATCH", selected, EXERCISE_IDS));
        assertSafe(report);
        return report;
    }

    /**
     * Separate closed explanation audit. Raw own-record values and menu text stay in memory.
     * This independently reconstructs the public renderer's arithmetic from read-only records;
     * selected evidence alone is not proof of a concrete record-to-menu explanation.
     */
    boolean displayedNutritionMatchesOwnRecords(
            List<com.daniel.health.morrow.ui.MenuNutritionDetailsSheet.Row> rows,
            NearbyRestaurantsActivity.Menu menu, String relationshipType) {
        if (rows == null || menu == null || goal == null || !"READY".equals(expectedStatus)
                || !"KNOWN".equals(menu.portionStatus) || menu.portion.isEmpty()) return false;
        String[] keys = {"calories", "carbohydrate", "protein", "fat"};
        double[] supplied = {menu.calories, menu.carbohydrate, menu.protein, menu.fat};
        BigDecimal[] recorded = {food.todayCalories, food.todayCarb, food.todayProtein, food.todayFat};
        BigDecimal calories = BigDecimal.valueOf(goal);
        BigDecimal[] targets = {calories,
                calories.multiply(new BigDecimal("0.50")).divide(new BigDecimal("4"), 1, RoundingMode.HALF_UP),
                calories.multiply(new BigDecimal("0.20")).divide(new BigDecimal("4"), 1, RoundingMode.HALF_UP),
                calories.multiply(new BigDecimal("0.30")).divide(new BigDecimal("9"), 1, RoundingMode.HALF_UP)};
        FoodSummary prior = FoodSummary.of(foodRows, day.minusDays(1));
        Set<String> expected = new HashSet<>(), seen = new HashSet<>();
        for (int index = 0; index < keys.length; index++)
            if (Double.isFinite(supplied[index]) && supplied[index] >= 0) expected.add(keys[index]);
        for (var row : rows) {
            int index = java.util.Arrays.asList(keys).indexOf(row.key);
            if (index < 0 || !expected.contains(row.key) || !seen.add(row.key)) return false;
            BigDecimal current = food.todayRecorded && food.todayCount > 0 ? recorded[index] : null;
            BigDecimal added = BigDecimal.valueOf(supplied[index]);
            BigDecimal projected = current == null ? null : current.add(added);
            BigDecimal previous = index == 2 && "PREVIOUS_DAY_PROTEIN_PLAN".equals(relationshipType)
                    && prior.todayRecorded ? prior.todayProtein : null;
            if (!same(current, row.recorded) || !same(added, row.menu) || !same(projected, row.projected)
                    || !same(targets[index], row.target) || !same(previous, row.previousDay)
                    || !(index == 0 ? "kcal" : "g").equals(row.unit)) return false;
        }
        return !seen.isEmpty() && seen.equals(expected);
    }

    JsonObject observeGroundedReasons(NearbyRestaurantsActivity.PlacesResult result) {
        JsonObject oldProof = observe(result);
        boolean context = oldProof.get("savedGoalAndAggregatesMatch").getAsBoolean();
        JsonObject out = new JsonObject();
        JsonArray selections = new JsonArray();
        int verified = 0, goalFood = 0, nameOnly = 0, limited = 0, legacy = 0;
        int activityContext = 0, activityConcrete = 0, activityBurn = 0, activityRelationship = 0;
        int previousSelected = 0, previousVerified = 0, previousNutrient = 0, previousExerciseDetails = 0;
        FoodSummary previousFood = FoodSummary.of(foodRows, day.minusDays(1));
        boolean previousExerciseAvailable = exerciseRows.stream().anyMatch(row -> row.date.equals(day.minusDays(1)));
        List<NearbyRestaurantsActivity.MenuComparisonRanking> rankings = result == null
                ? Collections.emptyList() : result.menuPersonalization.rankings;
        for (NearbyRestaurantsActivity.MenuComparisonRanking ranking : rankings) {
            NearbyRestaurantsActivity.Menu menu = null;
            for (NearbyRestaurantsActivity.Place place : result.places) for (NearbyRestaurantsActivity.Menu candidate : place.menus)
                if (ranking.comparisonRef.equals(candidate.comparisonRef)) { menu = candidate; break; }
            NearbyRestaurantsActivity.MenuRecommendationExplanation explanation = ranking.explanation;
            String type = explanation == null ? "LEGACY_FACTS_ONLY" : explanation.type;
            boolean resolved = menu != null && menu.publicFactsOnly() && !menu.developmentPreview && menu.eligibleComparisonRef();
            boolean numeric = resolved && "KNOWN".equals(menu.portionStatus) && !menu.portion.isEmpty() && menu.hasPublishedNutrition();
            boolean condition = false, exact = false, exerciseSelected = false, exerciseMentioned = false;
            boolean exerciseBurnMatches = false, exerciseRelationship = false;
            ExerciseRow todayActivity = todayMenuExercises(exerciseRows).stream().findFirst().orElse(null);
            ExerciseRow previousActivity = previousMenuExercises(exerciseRows, day).stream().findFirst().orElse(null);
            ExerciseRow activity = todayActivity == null ? previousActivity : todayActivity;
            boolean previousExercise = activity != null && activity.date.equals(day.minusDays(1));
            boolean previousType = "PREVIOUS_DAY_PROTEIN_PLAN".equals(type) || "PREVIOUS_DAY_VARIETY".equals(type);
            boolean previousEvidenceSelected = menuEvidence.get("C_PREVIOUS_DAY") != null
                    && ranking.reasons.contains(menuEvidence.get("C_PREVIOUS_DAY"));
            boolean shortPreviousSummary = explanation != null && explanation.summary.contains("어제")
                    && explanation.summary.codePointCount(0, explanation.summary.length()) <= 120
                    && !explanation.summary.contains("\n");
            boolean previousRelationship = false, previousExerciseDetail = false;
            String expected = null;
            List<String> expectedDetails = new ArrayList<>();
            if (explanation == null) legacy++;
            else if (resolved) {
                BigDecimal target = goal != null && "READY".equals(expectedStatus)
                        ? BigDecimal.valueOf(goal).multiply(new BigDecimal("0.20")).divide(new BigDecimal("4"), 1, RoundingMode.HALF_UP) : null;
                BigDecimal menuProtein = Double.isFinite(menu.protein) ? BigDecimal.valueOf(menu.protein) : null;
                BigDecimal menuCalories = Double.isFinite(menu.calories) ? BigDecimal.valueOf(menu.calories) : null;
                if ("PROTEIN_PLAN_PROGRESS".equals(type) || "ACTIVITY_PROTEIN_PLAN".equals(type)
                        || "PREVIOUS_DAY_PROTEIN_PLAN".equals(type)) {
                    boolean active = "ACTIVITY_PROTEIN_PLAN".equals(type);
                    boolean prior = "PREVIOUS_DAY_PROTEIN_PLAN".equals(type);
                    condition = numeric && food.todayRecorded && food.todayCount > 0 && food.todayProtein != null
                            && food.todayProtein.signum() >= 0 && target != null && target.signum() > 0
                            && menuProtein != null && menuProtein.signum() > 0
                            && food.todayProtein.compareTo(target) < 0
                            && food.todayProtein.add(menuProtein).compareTo(target) <= 0
                            && (!active || activity != null)
                            && (!prior || previousFood.todayRecorded && previousFood.todayCount > 0
                                && previousFood.todayProtein != null && previousFood.todayProtein.signum() >= 0
                                && previousFood.todayProtein.compareTo(target) < 0
                                && ranking.reasons.contains(menuEvidence.get("C_PREVIOUS_DAY")));
                    if (condition) {
                        expected = prior ? "어제와 오늘 식사 기록을 살펴보고, 단백질을 보탤 수 있는 메뉴를 골랐어요."
                                : active ? previousExercise ? "어제 운동 기록도 살펴보고, 오늘은 단백질을 보탤 수 있는 메뉴를 골랐어요."
                                : "운동한 오늘, 하루 목표 안에서 단백질을 보탤 수 있는 메뉴를 골랐어요."
                                : "오늘 식사에 단백질을 보태면서 하루 목표를 맞추기 좋은 메뉴예요.";
                        if (prior) expectedDetails.add("어제 식사 기록의 단백질은 " + plain(previousFood.todayProtein)
                                + " g으로, 하루 목표 " + plain(target) + " g보다 적었어요.");
                        if (active) expectedDetails.add(activityDetail(activity));
                        expectedDetails.add("‘" + explanationText(menu.name) + "’ 메뉴의 단백질 "
                                + plain(menuProtein) + " g을 더하면 오늘 기록은 " + plain(food.todayProtein)
                                + " g에서 " + plain(food.todayProtein.add(menuProtein)) + " g이 돼요(하루 목표 "
                                + plain(target) + " g).");
                        if (prior && previousActivity != null) expectedDetails.add(activityDetail(previousActivity));
                    }
                    // A previous-day protein relationship is based on two meal records. An activity
                    // appended in its details is not, on its own, proof that exercise drove selection.
                    exerciseSelected = active && menuProtein != null
                            && ranking.reasons.contains(menuEvidence.get(prior || previousExercise ? "C_PREVIOUS_DAY" : "C_EXERCISES"))
                            && ranking.reasons.contains(menuEvidence.get("C_COMPOSITION"))
                            && ranking.reasons.contains(menuEvidence.get("C_PROTEIN_PLAN"))
                            && ranking.reasons.contains("이 메뉴의 공개 단백질은 " + plain(menuProtein) + " g이에요.");
                } else if ("CALORIE_PLAN_FIT".equals(type) || "ACTIVITY_CALORIE_PLAN".equals(type)) {
                    boolean active = "ACTIVITY_CALORIE_PLAN".equals(type);
                    condition = numeric && food.todayRecorded && food.todayCount > 0 && food.todayCalories != null
                            && food.todayCalories.signum() >= 0 && goal != null && goal > 0
                            && menuCalories != null && menuCalories.signum() > 0
                            && food.todayCalories.compareTo(BigDecimal.valueOf(goal)) < 0
                            && food.todayCalories.add(menuCalories).compareTo(BigDecimal.valueOf(goal)) <= 0
                            && (!active || activity != null);
                    if (condition) {
                        expected = active ? previousExercise
                                ? "어제 운동과 오늘 식사 기록을 살펴보고, 하루 섭취 목표에 맞춰 골랐어요."
                                : "오늘 운동과 식사 기록을 함께 살펴보고, 하루 섭취 목표에 맞춰 골랐어요."
                                : "오늘 섭취 기록과 비교해, 하루 목표 안에서 고를 수 있는 메뉴예요.";
                        if (active) expectedDetails.add(activityDetail(activity));
                        expectedDetails.add("‘" + explanationText(menu.name) + "’ 메뉴의 열량 " + plain(menuCalories)
                                + " kcal를 더하면 오늘 섭취 기록은 " + plain(food.todayCalories) + " kcal에서 "
                                + plain(food.todayCalories.add(menuCalories)) + " kcal가 돼요. 하루 섭취 목표는 " + goal + " kcal예요.");
                    }
                    exerciseSelected = active && menuCalories != null && ranking.reasons.contains(menuEvidence.get(previousExercise ? "C_PREVIOUS_DAY" : "C_EXERCISES"))
                            && ranking.reasons.contains(menuEvidence.get("C_TODAY"))
                            && ranking.reasons.contains(menuEvidence.get("C_GOAL"))
                            && ranking.reasons.contains("이 메뉴의 공개 열량은 " + plain(menuCalories) + " kcal예요.");
                } else if ("NAME_VARIETY".equals(type) || "PREVIOUS_DAY_VARIETY".equals(type)) {
                    boolean prior = "PREVIOUS_DAY_VARIETY".equals(type);
                    final String menuName = menu.name;
                    List<FoodRow> examined = prior ? previousMenuFoods(foodRows, day)
                            : foodRows.stream().sorted(FoodRow.ORDER).limit(20).collect(Collectors.toList());
                    String previous = examined.stream().map(row -> row.name).filter(name -> !normalizedName(name).isEmpty()).findFirst().orElse(null);
                    condition = previous != null && examined.stream().noneMatch(row -> normalizedName(row.name).equals(normalizedName(menuName)))
                            && (!prior || ranking.reasons.contains(menuEvidence.get("C_PREVIOUS_DAY")));
                    if (condition) {
                        expected = prior ? "어제 식사 기록을 참고해, 다른 메뉴도 골라봤어요." : "최근 식사 기록을 참고해, 다른 메뉴도 골라봤어요.";
                        expectedDetails.add("살펴본 " + (prior ? "어제 " : "") + "식사 기록에는 ‘" + explanationText(previous)
                                + "’ 메뉴가 있어요. ‘" + explanationText(menu.name) + "’ 메뉴는 살펴본 목록의 메뉴와 이름이 달라요.");
                        if (prior && previousActivity != null) expectedDetails.add(activityDetail(previousActivity));
                    }
                } else if ("INFORMATION_LIMITED".equals(type)) {
                    condition = true;
                    expected = "확인된 메뉴 정보는 있지만, 개인화 추천 근거는 아직 충분하지 않아요.";
                    expectedDetails.add("현재 기록과 확인된 메뉴 정보만으로는 이 메뉴를 더 추천할 구체적인 근거가 부족해요.");
                }
                exact = context && condition && expected != null && expected.equals(explanation.summary)
                        && expectedDetails.equals(explanation.details);
                previousRelationship = previousType && exact && previousEvidenceSelected && shortPreviousSummary;
                previousExerciseDetail = previousType && exact && previousActivity != null
                        && explanation.details.contains(activityDetail(previousActivity));
                if (context && previousEvidenceSelected) previousSelected++;
                if (previousRelationship) {
                    previousVerified++;
                    if ("PREVIOUS_DAY_PROTEIN_PLAN".equals(type)) previousNutrient++;
                }
                if (previousExerciseDetail) previousExerciseDetails++;
                ExerciseRow describedActivity = "PREVIOUS_DAY_PROTEIN_PLAN".equals(type) ? previousActivity : activity;
                if (("ACTIVITY_PROTEIN_PLAN".equals(type) || "ACTIVITY_CALORIE_PLAN".equals(type)
                        || "PREVIOUS_DAY_PROTEIN_PLAN".equals(type)) && describedActivity != null) {
                    exerciseMentioned = explanation.details.stream().anyMatch(line -> line.contains("‘" + explanationText(describedActivity.name) + "’ " + describedActivity.duration + "분"));
                    exerciseBurnMatches = explanation.details.contains(activityDetail(describedActivity));
                    exerciseRelationship = exact && exerciseSelected && exerciseMentioned && exerciseBurnMatches;
                }
                if (exact) {
                    verified++;
                    if ("NAME_VARIETY".equals(type) || "PREVIOUS_DAY_VARIETY".equals(type)) nameOnly++;
                    else if ("INFORMATION_LIMITED".equals(type)) limited++;
                    else goalFood++;
                }
                if (context && condition && exerciseSelected) activityContext++;
                if (context && condition && exerciseMentioned) activityConcrete++;
                if (context && condition && exerciseBurnMatches) activityBurn++;
                if (exerciseRelationship) activityRelationship++;
            }
            JsonObject item = new JsonObject();
            item.addProperty("selectionIndex", selections.size()); item.addProperty("type", type);
            item.addProperty("officialMenuResolved", resolved); item.addProperty("recordAndMenuConditionsMatch", context && condition);
            item.addProperty("exactOwnRecordExplanationMatches", exact);
            item.addProperty("exerciseContextActuallySelected", context && exerciseSelected);
            item.addProperty("exerciseNameAndDurationInDetails", context && exerciseMentioned);
            item.addProperty("recordedExerciseBurnValueOrUnknownMatches", context && exerciseBurnMatches);
            item.addProperty("exerciseToMenuRelationshipVerified", exerciseRelationship);
            item.addProperty("previousDayEvidenceActuallySelected", context && previousEvidenceSelected);
            item.addProperty("shortSummaryMentionsPreviousDay", shortPreviousSummary);
            item.addProperty("previousDayRelationshipVerified", previousRelationship);
            // Detail presence is deliberately separate from the exercise-driven choice proof above.
            item.addProperty("previousDayExerciseDetailsMatchOwnRecords", previousExerciseDetail);
            selections.add(item);
        }
        out.addProperty("ownGoalAndRecordAggregatesMatch", context);
        out.addProperty("todayFoodAvailable", food.todayRecorded);
        out.addProperty("todayExerciseAvailable", exercise.todayRecorded);
        out.addProperty("previousDayFoodAvailable", previousFood.todayRecorded);
        out.addProperty("previousDayExerciseAvailable", previousExerciseAvailable);
        out.addProperty("recentFoodRecordedDays", food.recordedDays);
        out.addProperty("selectedMenuCount", rankings.size());
        out.addProperty("verifiedExplanationCount", verified);
        out.addProperty("verifiedGoalFoodRelationshipCount", goalFood);
        out.addProperty("verifiedMenuNameAlternativeCount", nameOnly);
        out.addProperty("honestInformationLimitedCount", limited);
        out.addProperty("legacyFactsOnlyCount", legacy);
        out.addProperty("exerciseContextSelectedCount", activityContext);
        out.addProperty("concreteExerciseDetailCount", activityConcrete);
        out.addProperty("recordedExerciseBurnDetailCount", activityBurn);
        out.addProperty("verifiedExerciseMenuRelationshipCount", activityRelationship);
        out.addProperty("previousDayEvidenceSelectedCount", previousSelected);
        out.addProperty("verifiedPreviousDayRelationshipCount", previousVerified);
        out.addProperty("verifiedPreviousDayNutrientRelationshipCount", previousNutrient);
        out.addProperty("previousDayExerciseDetailCount", previousExerciseDetails);
        out.addProperty("allSelectedExplanationsMatchOwnRecords", context && !rankings.isEmpty() && legacy == 0 && verified == rankings.size());
        out.add("selections", selections);
        assertGroundedSafe(out);
        return out;
    }

    /** The new explanation report is separately allowlisted; the legacy report contract is unchanged. */
    static void assertGroundedSafe(JsonObject report) {
        try {
            Set<String> booleanKeys = Set.of("ownGoalAndRecordAggregatesMatch", "todayFoodAvailable", "todayExerciseAvailable",
                    "previousDayFoodAvailable", "previousDayExerciseAvailable", "allSelectedExplanationsMatchOwnRecords");
            Set<String> countKeys = Set.of("recentFoodRecordedDays", "selectedMenuCount", "verifiedExplanationCount",
                    "verifiedGoalFoodRelationshipCount", "verifiedMenuNameAlternativeCount", "honestInformationLimitedCount",
                    "legacyFactsOnlyCount", "exerciseContextSelectedCount", "concreteExerciseDetailCount",
                    "recordedExerciseBurnDetailCount", "verifiedExerciseMenuRelationshipCount",
                    "previousDayEvidenceSelectedCount", "verifiedPreviousDayRelationshipCount",
                    "verifiedPreviousDayNutrientRelationshipCount", "previousDayExerciseDetailCount");
            Set<String> expected = new HashSet<>(booleanKeys); expected.addAll(countKeys); expected.add("selections");
            if (report == null || !report.keySet().equals(expected)) unsafe();
            for (String key : booleanKeys) if (!isBoolean(report.get(key))) unsafe();
            for (String key : countKeys) {
                if (!isNumber(report.get(key)) || report.get(key).getAsDouble() != report.get(key).getAsInt()
                        || report.get(key).getAsInt() < 0 || report.get(key).getAsInt() > 7) unsafe();
            }
            JsonArray rows = report.getAsJsonArray("selections");
            if (rows == null || rows.size() > 3 || rows.size() != report.get("selectedMenuCount").getAsInt()) unsafe();
            Set<String> rowKeys = Set.of("selectionIndex", "type", "officialMenuResolved", "recordAndMenuConditionsMatch",
                    "exactOwnRecordExplanationMatches", "exerciseContextActuallySelected", "exerciseNameAndDurationInDetails",
                    "recordedExerciseBurnValueOrUnknownMatches", "exerciseToMenuRelationshipVerified",
                    "previousDayEvidenceActuallySelected", "shortSummaryMentionsPreviousDay", "previousDayRelationshipVerified",
                    "previousDayExerciseDetailsMatchOwnRecords");
            Set<String> types = Set.of("LEGACY_FACTS_ONLY", "PROTEIN_PLAN_PROGRESS", "ACTIVITY_PROTEIN_PLAN",
                    "CALORIE_PLAN_FIT", "ACTIVITY_CALORIE_PLAN", "NAME_VARIETY", "INFORMATION_LIMITED", "PROTEIN_ENERGY_TRADEOFF",
                    "PREVIOUS_DAY_PROTEIN_PLAN", "PREVIOUS_DAY_VARIETY");
            for (int index = 0; index < rows.size(); index++) {
                JsonObject row = rows.get(index).getAsJsonObject();
                if (!row.keySet().equals(rowKeys) || !types.contains(text(row, "type"))
                        || !isNumber(row.get("selectionIndex")) || row.get("selectionIndex").getAsInt() != index) unsafe();
                for (String key : rowKeys) if (!"selectionIndex".equals(key) && !"type".equals(key)
                        && !isBoolean(row.get(key))) unsafe();
            }
        } catch (RuntimeException invalid) { unsafe(); }
    }

    private static String explanationText(String value) {
        String cleaned = value == null ? "" : value.replaceAll("[\\p{Cc}\\p{Cf}]", " ").replaceAll("\\s+", " ").strip();
        return cleaned.codePointCount(0, cleaned.length()) <= 80 ? cleaned
                : cleaned.substring(0, cleaned.offsetByCodePoints(0, 79)) + "…";
    }
    private static String activityDetail(ExerciseRow row) {
        String day = row.date.equals(row.end.minusDays(1)) ? "어제" : "오늘";
        if (row.caloriesBurned != null && row.caloriesBurned == 0)
            return day + " 기록한 ‘" + explanationText(row.name) + "’ " + row.duration + "분의 소모량은 0 kcal로 기록돼 있어요.";
        if (row.caloriesBurned != null && row.caloriesBurned > 0)
            return day + " 기록한 ‘" + explanationText(row.name) + "’ " + row.duration
                    + "분의 예상 소모량은 약 " + row.caloriesBurned + " kcal예요.";
        return day + " ‘" + explanationText(row.name) + "’ " + row.duration
                + "분을 기록했어요. 소모 칼로리는 기록되지 않았어요.";
    }
    private static String normalizedName(String value) {
        return value == null ? "" : Normalizer.normalize(value, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]", "");
    }

    private Selected selected(NearbyRestaurantsActivity.PlacesResult result) {
        Selected found = new Selected();
        if (result == null) return found;
        if ("COMPARED".equals(result.menuPersonalization.status)) {
            for (NearbyRestaurantsActivity.MenuComparisonRanking ranking : result.menuPersonalization.rankings) {
                boolean personal = false;
                for (String line : ranking.reasons) {
                    String focus = FOCUS_LINES.get(line); if (focus != null) found.focus.add(focus);
                    List<String> ids = idsFor(menuEvidence, line);
                    if (ids.size() == 1) { found.menu.add(ids.get(0)); personal = true; }
                    else if (ids.size() > 1) found.unresolved = true;
                }
                if (!personal) found.unresolved = true;
            }
        }
        if ("READY".equals(result.mealGuidance.status)) for (NearbyRestaurantsActivity.MealDirection direction : result.mealGuidance.directions) {
            Set<String> ids = exactJoinedEvidence(direction.reason, mealEvidence);
            if (ids == null) found.unresolved = true; else found.meal.addAll(ids);
        }
        return found;
    }

    private static Set<String> exactJoinedEvidence(String reason, Map<String, String> evidence) {
        List<List<String>> matches = new ArrayList<>();
        permute(reason, evidence, new ArrayList<>(), new LinkedHashSet<>(), matches);
        if (matches.isEmpty()) return null;
        Set<String> first = new LinkedHashSet<>(matches.get(0));
        for (List<String> match : matches) if (!first.equals(new LinkedHashSet<>(match))) return null;
        return first;
    }

    private static void permute(String reason, Map<String, String> evidence, List<String> ids,
            Set<String> used, List<List<String>> matches) {
        if (!ids.isEmpty()) {
            String joined = String.join(" ", ids.stream().map(evidence::get).collect(Collectors.toList()));
            if (joined.equals(reason)) matches.add(new ArrayList<>(ids));
            if (!reason.startsWith(joined) || ids.size() == 4) return;
        }
        for (String id : evidence.keySet()) if (used.add(id)) {
            ids.add(id); permute(reason, evidence, ids, used, matches); ids.remove(ids.size() - 1); used.remove(id);
        }
    }

    private static JsonObject evidence(String availability, String calculation, Selected selected, Set<String> category) {
        List<String> menu = selected.menu.stream().filter(category::contains).sorted().collect(Collectors.toList());
        List<String> meal = selected.meal.stream().filter(category::contains).sorted().collect(Collectors.toList());
        LinkedHashSet<String> all = new LinkedHashSet<>(); all.addAll(menu); all.addAll(meal);
        JsonObject value = new JsonObject();
        value.addProperty("availability", availability); value.addProperty("calculation", calculation);
        value.addProperty("selectedByMenuComparison", !menu.isEmpty());
        value.addProperty("selectedByMealGuidance", !meal.isEmpty());
        value.addProperty("selectedTypeCount", all.size()); value.add("selectedTypes", strings(all));
        return value;
    }

    /** Refuses free text, raw health values and unknown fields before a report can be persisted. */
    static void assertSafe(JsonObject report) {
        try { validateSafe(report); }
        catch (RuntimeException invalid) { unsafe(); }
    }

    private static void validateSafe(JsonObject report) {
        Set<String> top = Set.of("captureMode", "readOnlyRequestCount", "healthRecordWriteCount",
                "personalizationStatusMatches", "asOfDateMatches", "savedGoalMatches", "weightGoalDirectionMatches",
                "todayFoodAggregateMatches", "recentFoodAggregateMatches", "todayExerciseAggregateMatches",
                "recentExerciseAggregateMatches", "savedGoalAndAggregatesMatch", "mealGuidanceStatus",
                "menuPersonalizationStatus", "proofLevel", "unresolvedReasonMapping", "menuFocusTypes",
                "goalEvidence", "foodEvidence", "exerciseEvidence");
        if (report == null || !report.keySet().equals(top)) unsafe();
        if (!"THREE_READ_ONLY_GETS_IN_MEMORY".equals(text(report, "captureMode"))
                || !isNumber(report.get("readOnlyRequestCount")) || !isNumber(report.get("healthRecordWriteCount"))
                || report.get("readOnlyRequestCount").getAsInt() != 3
                || report.get("healthRecordWriteCount").getAsInt() != 0) unsafe();
        stringsOnly(report.getAsJsonArray("menuFocusTypes"), new HashSet<>(FOCUS_LINES.values()));
        for (String key : List.of("personalizationStatusMatches", "asOfDateMatches", "savedGoalMatches",
                "weightGoalDirectionMatches", "todayFoodAggregateMatches", "recentFoodAggregateMatches",
                "todayExerciseAggregateMatches", "recentExerciseAggregateMatches", "savedGoalAndAggregatesMatch",
                "unresolvedReasonMapping")) if (!isBoolean(report.get(key))) unsafe();
        for (String key : List.of("goalEvidence", "foodEvidence", "exerciseEvidence")) {
            JsonObject item = report.getAsJsonObject(key);
            if (item == null || !item.keySet().equals(Set.of("availability", "calculation",
                    "selectedByMenuComparison", "selectedByMealGuidance", "selectedTypeCount", "selectedTypes"))) unsafe();
            JsonArray ids = item.getAsJsonArray("selectedTypes"); stringsOnly(ids, EVIDENCE_IDS);
            if (!isBoolean(item.get("selectedByMenuComparison")) || !isBoolean(item.get("selectedByMealGuidance"))
                    || !isNumber(item.get("selectedTypeCount"))) unsafe();
            if (item.get("selectedTypeCount").getAsInt() != ids.size()) unsafe();
            String availability = text(item, "availability"), calculation = text(item, "calculation");
            if (!Set.of("AVAILABLE", "NO_SAVED_GOAL", "NO_RECORDS", "RECENT_RECORDS_ONLY", "UNDETERMINED",
                    "TODAY_AND_RECENT_RECORDS").contains(availability)
                    || !Set.of("MATCHED", "MISMATCH", "NOT_APPLICABLE_NO_SAVED_GOAL",
                    "NOT_APPLICABLE_NO_RECORDS").contains(calculation)) unsafe();
        }
        if (!Set.of("READY", "DISABLED", "NOT_CONSENTED", "INSUFFICIENT_RECORDS", "UNAVAILABLE",
                "NO_ELIGIBLE_MENUS", "NO_USEFUL_SELECTION", "REVIEW_REQUIRED", "COMPARED", "UNKNOWN")
                .contains(text(report, "mealGuidanceStatus"))
                || !Set.of("READY", "DISABLED", "NOT_CONSENTED", "INSUFFICIENT_RECORDS", "UNAVAILABLE",
                "NO_ELIGIBLE_MENUS", "NO_USEFUL_SELECTION", "REVIEW_REQUIRED", "COMPARED", "UNKNOWN")
                .contains(text(report, "menuPersonalizationStatus"))) unsafe();
        if (!Set.of("CONTEXT_MISMATCH", "PARTIAL_EXACT_EVIDENCE_MATCH",
                "CONTEXT_MATCH_NO_SELECTED_EVIDENCE", "EXACT_SELECTED_EVIDENCE_MATCH")
                .contains(text(report, "proofLevel"))) unsafe();
    }

    private static Map<String, String> mealEvidence(Integer goal, BigDecimal latest, BigDecimal target,
            FoodSummary food, ExerciseSummary exercise, List<FoodRow> foods, List<ExerciseRow> exercises) {
        Map<String, String> out = new LinkedHashMap<>();
        if (goal != null) out.put("SAVED_GOAL", "저장한 하루 목표는 " + goal + " kcal예요. 끼니별 허용량은 아니에요.");
        if (food.todayRecorded) out.put("TODAY_FOOD", "오늘 음식 " + food.todayCount + "건이 기록되어 있어요."
                + (food.todayCalories == null ? " 열량은 확인되지 않았어요." : " 기록 열량은 " + plain(food.todayCalories) + " kcal예요.")
                + " 실제 섭취 전체를 뜻하지는 않아요.");
        if (food.recordedDays > 0) out.put("RECENT_FOOD", "최근 기록한 음식: " + foodNames(foods)
                + ". 일부 기록만 참고하며 실제 섭취 전체를 뜻하지 않아요.");
        if (exercise.todayRecorded) out.put("TODAY_EXERCISE", "오늘 기록한 운동: " + exerciseNames(exercises)
                + ". 기록 소모량은 추정치이며 추가 섭취 허용량이 아니에요.");
        if (exercise.recordedDays > 0) out.put("RECENT_EXERCISE", "최근 7일 중 " + exercise.recordedDays + "일 · "
                + plain(exercise.totalMinutes) + "분의 운동 기록이 있어요.");
        weightEvidence(out, latest, target, false);
        return out;
    }

    private static Map<String, String> menuEvidence(Integer goal, BigDecimal latest, BigDecimal target,
            FoodSummary food, List<FoodRow> foods, List<ExerciseRow> exercises) {
        Map<String, String> out = new LinkedHashMap<>();
        if (goal != null) out.put("C_GOAL", "저장한 하루 목표는 " + goal + " kcal예요. 한 끼의 섭취 제한은 아니에요.");
        out.put("C_TODAY", food.todayRecorded && food.todayCalories != null
                ? "오늘 입력한 음식 기록은 " + plain(food.todayCalories) + " kcal예요. 입력하지 않은 식사는 포함되지 않아요."
                : food.todayRecorded ? "오늘 음식 기록은 있지만 열량이 확인되지 않았어요."
                : "오늘 음식 기록이 없어요. 실제 섭취량이 0이라는 뜻은 아니에요.");
        if (food.recordedDays >= 3 && food.averageCalories != null) out.put("C_RECENT", "최근 7일 중 "
                + food.recordedDays + "일의 기록을 참고했어요. 기록한 날의 평균은 " + plain(food.averageCalories)
                + " kcal이며 무기록일은 제외했어요.");
        if (food.todayRecorded) out.put("C_COMPOSITION", "오늘 기록한 영양소: 탄수화물 " + grams(food.todayCarb)
                + " · 단백질 " + grams(food.todayProtein) + " · 지방 " + grams(food.todayFat) + ". 일부 기록일 수 있어요.");
        if (!foods.isEmpty()) out.put("C_FOODS", "최근 기록한 음식: " + foodNames(foods)
                + ". 기록되지 않은 식사는 포함하지 않아요.");
        String todayExercises = menuExerciseNames(exercises);
        if (!todayExercises.isEmpty()) out.put("C_EXERCISES", "오늘 기록한 운동 일부: " + todayExercises
                + ". 소모량은 추정치이며 추가 섭취 허용량이 아니에요.");
        weightEvidence(out, latest, target, true);
        return out;
    }

    private static void weightEvidence(Map<String, String> out, BigDecimal latest, BigDecimal target, boolean menu) {
        if (latest == null || target == null) return;
        int direction = target.compareTo(latest); String word = direction < 0 ? "감량" : direction > 0 ? "증량" : "유지";
        if (menu) out.put("C_WEIGHT_GOAL", "체중 목표 방향: " + word + ". 특정 식당의 건강 적합성을 뜻하지 않아요.");
        else out.put(direction < 0 ? "WEIGHT_LOSS_GOAL" : direction > 0 ? "WEIGHT_GAIN_GOAL" : "WEIGHT_MAINTAIN_GOAL",
                direction < 0 ? "현재 기록보다 낮은 목표 체중을 저장했어요."
                        : direction > 0 ? "현재 기록보다 높은 목표 체중을 저장했어요."
                        : "현재 기록과 같은 목표 체중을 저장했어요.");
    }

    private static String foodNames(List<FoodRow> rows) {
        LinkedHashSet<String> names = new LinkedHashSet<>();
        rows.stream().sorted(FoodRow.ORDER).limit(6).forEach(row -> names.add(row.name));
        return String.join(" · ", names);
    }
    private static String exerciseNames(List<ExerciseRow> rows) {
        List<String> names = new ArrayList<>(); rows.stream().filter(row -> row.date.equals(rows.isEmpty() ? null : rows.get(0).end))
                .sorted(ExerciseRow.ORDER).limit(4).forEach(row -> names.add(row.name + " " + row.duration + "분"));
        return String.join(" · ", names);
    }
    private static String menuExerciseNames(List<ExerciseRow> rows) {
        List<String> names = new ArrayList<>();
        todayMenuExercises(rows).forEach(row -> names.add(row.name + " " + row.duration + "분"
                + (row.caloriesBurned != null && row.caloriesBurned >= 0
                ? " (기록된 예상 소모량 " + row.caloriesBurned + " kcal)" : " (소모 칼로리 미기록)")));
        return String.join(" · ", names);
    }
    private static List<ExerciseRow> todayMenuExercises(List<ExerciseRow> rows) {
        return rows.stream().sorted(ExerciseRow.ORDER).limit(12)
                .filter(row -> row.date.equals(row.end) && !explanationText(row.name).isBlank() && row.duration > 0)
                .limit(4).collect(Collectors.toList());
    }

    private static List<FoodRow> previousMenuFoods(List<FoodRow> rows, LocalDate day) {
        return rows.stream().filter(row -> row.date.equals(day.minusDays(1))).sorted(FoodRow.ORDER).limit(4).collect(Collectors.toList());
    }

    private static List<ExerciseRow> previousMenuExercises(List<ExerciseRow> rows, LocalDate day) {
        return rows.stream().filter(row -> row.date.equals(day.minusDays(1))).sorted(ExerciseRow.ORDER).limit(4)
                .filter(row -> !explanationText(row.name).isBlank() && row.duration > 0).collect(Collectors.toList());
    }

    /** Independent reconstruction of yesterday's bounded evidence; no raw values leave RAM. */
    private static String previousDayEvidence(LocalDate day, List<FoodRow> foods, List<ExerciseRow> exercises) {
        LocalDate yesterday = day.minusDays(1);
        List<FoodRow> dayFoods = foods.stream().filter(row -> row.date.equals(yesterday)).collect(Collectors.toList());
        List<ExerciseRow> dayExercises = exercises.stream().filter(row -> row.date.equals(yesterday)).collect(Collectors.toList());
        if (dayFoods.isEmpty() && dayExercises.isEmpty()) return null;
        FoodSummary food = FoodSummary.of(dayFoods, yesterday);
        StringBuilder text = new StringBuilder();
        if (!dayFoods.isEmpty()) {
            text.append("어제 식사 기록 ").append(dayFoods.size()).append("건: 열량 ")
                    .append(amount(food.todayCalories, " kcal")).append(" · 단백질 ").append(amount(food.todayProtein, " g")).append(". ");
            previousMenuFoods(foods, day).stream().map(row -> priorName(row.name)).filter(name -> !name.isBlank()).findFirst()
                    .ifPresent(name -> text.append("살펴본 어제 음식: ").append(name).append(". "));
        }
        if (!dayExercises.isEmpty()) {
            BigDecimal minutes = BigDecimal.ZERO, burn = BigDecimal.ZERO;
            for (ExerciseRow row : dayExercises) {
                minutes = minutes == null || row.duration < 0 ? null : minutes.add(BigDecimal.valueOf(row.duration));
                burn = burn == null || row.caloriesBurned == null || row.caloriesBurned < 0 ? null : burn.add(BigDecimal.valueOf(row.caloriesBurned));
            }
            text.append("어제 운동 기록 ").append(dayExercises.size()).append("건: 시간 ").append(amount(minutes, "분"))
                    .append(" · 기록된 예상 소모량 ").append(amount(burn, " kcal")).append(". ");
            previousMenuExercises(exercises, day).stream().findFirst().ifPresent(row -> text.append("살펴본 어제 운동: ")
                    .append(priorName(row.name)).append(" ").append(row.duration).append("분 (")
                    .append(row.caloriesBurned != null && row.caloriesBurned >= 0 ? "기록된 예상 소모량 " + row.caloriesBurned + " kcal" : "소모 칼로리 미기록")
                    .append("). "));
        }
        String evidence = text.append("일부 기록일 수 있으며 오늘 기록과 합산하거나 부족분을 이월하지 않아요.").toString();
        return evidence.length() <= 500 ? evidence : null;
    }

    private static String amount(BigDecimal value, String unit) { return value == null || value.signum() < 0 ? "미확인" : plain(value) + unit; }
    private static String priorName(String value) {
        String clean = value == null ? "" : value.replaceAll("[\\p{Cc}\\p{Cf}]", " ").replaceAll("\\s+", " ").strip();
        return clean.codePointCount(0, clean.length()) <= 40 ? clean : clean.substring(0, clean.offsetByCodePoints(0, 39)) + "…";
    }

    private static List<FoodRow> foodRows(JsonArray data, LocalDate start, LocalDate end) {
        List<FoodRow> rows = new ArrayList<>();
        for (JsonElement value : data) {
            JsonObject row = value.getAsJsonObject(); LocalDate date = LocalDate.parse(requiredText(row, "date"));
            if (date.isBefore(start) || date.isAfter(end)) throw new IllegalArgumentException();
            rows.add(new FoodRow(date, longValue(row, "id"), bounded(requiredText(row, "foodName")),
                    decimal(row, "calories", true), decimal(row, "carbohydrate", true),
                    decimal(row, "protein", true), decimal(row, "fat", true)));
        }
        return rows;
    }
    private static List<ExerciseRow> exerciseRows(JsonArray data, LocalDate start, LocalDate end) {
        List<ExerciseRow> rows = new ArrayList<>();
        for (JsonElement value : data) {
            JsonObject row = value.getAsJsonObject(); LocalDate date = LocalDate.parse(requiredText(row, "date"));
            if (date.isBefore(start) || date.isAfter(end)) throw new IllegalArgumentException();
            rows.add(new ExerciseRow(date, longValue(row, "id"), bounded(requiredText(row, "exerciseName")),
                    integer(row, "duration", false), integer(row, "caloriesBurned", true), end));
        }
        return rows;
    }

    private interface ObjectRequest { void start(HealthGateway.Callback<JsonObject> callback); }
    private interface ArrayRequest { void start(HealthGateway.Callback<JsonArray> callback); }
    private static JsonObject awaitObject(ObjectRequest request) throws Exception {
        AtomicReference<JsonObject> value = new AtomicReference<>(); AtomicBoolean failed = new AtomicBoolean();
        request.start(new HealthGateway.Callback<JsonObject>() {
            @Override public void onSuccess(JsonObject data) { value.set(data); }
            @Override public void onError(ApiError error) { failed.set(true); }
        });
        await(() -> value.get() != null || failed.get());
        if (failed.get() || value.get() == null) throw new AssertionError("Read-only profile request failed");
        return value.get();
    }
    private static JsonArray awaitArray(ArrayRequest request) throws Exception {
        AtomicReference<JsonArray> value = new AtomicReference<>(); AtomicBoolean failed = new AtomicBoolean();
        request.start(new HealthGateway.Callback<JsonArray>() {
            @Override public void onSuccess(JsonArray data) { value.set(data); }
            @Override public void onError(ApiError error) { failed.set(true); }
        });
        await(() -> value.get() != null || failed.get());
        if (failed.get() || value.get() == null) throw new AssertionError("Read-only record request failed");
        return value.get();
    }
    private static void await(BooleanSupplier ready) {
        long until = SystemClock.uptimeMillis() + WAIT_MS;
        do { if (ready.getAsBoolean()) return; SystemClock.sleep(50); } while (SystemClock.uptimeMillis() < until);
        throw new AssertionError("Read-only evidence request timed out");
    }

    private static final class Selected {
        final Set<String> menu = new LinkedHashSet<>(), meal = new LinkedHashSet<>(), focus = new LinkedHashSet<>();
        boolean unresolved;
        Set<String> all() { LinkedHashSet<String> all = new LinkedHashSet<>(menu); all.addAll(meal); return all; }
    }
    private static final class FoodRow {
        static final Comparator<FoodRow> ORDER = Comparator.comparing((FoodRow row) -> row.date).reversed()
                .thenComparing(Comparator.comparingLong((FoodRow row) -> row.id).reversed());
        final LocalDate date; final long id; final String name; final BigDecimal calories, carb, protein, fat;
        FoodRow(LocalDate date, long id, String name, BigDecimal calories, BigDecimal carb, BigDecimal protein, BigDecimal fat) {
            this.date=date; this.id=id; this.name=name; this.calories=calories; this.carb=carb; this.protein=protein; this.fat=fat;
        }
    }
    private static final class ExerciseRow {
        static final Comparator<ExerciseRow> ORDER = Comparator.comparing((ExerciseRow row) -> row.date).reversed()
                .thenComparing(Comparator.comparingLong((ExerciseRow row) -> row.id).reversed());
        final LocalDate date, end; final long id; final String name; final int duration; final Integer caloriesBurned;
        ExerciseRow(LocalDate date, long id, String name, int duration, Integer caloriesBurned, LocalDate end) {
            this.date=date; this.id=id; this.name=name; this.duration=duration; this.caloriesBurned=caloriesBurned; this.end=end;
        }
    }
    private static final class FoodSummary {
        final boolean todayRecorded; final int todayCount, recordedDays;
        final BigDecimal todayCalories, todayCarb, todayProtein, todayFat;
        final BigDecimal averageCalories, averageCarb, averageProtein, averageFat;
        FoodSummary(boolean tr, int tc, int rd, BigDecimal ca, BigDecimal cb, BigDecimal p, BigDecimal f,
                BigDecimal aca, BigDecimal acb, BigDecimal ap, BigDecimal af) {
            todayRecorded=tr; todayCount=tc; recordedDays=rd; todayCalories=ca; todayCarb=cb;
            todayProtein=p; todayFat=f; averageCalories=aca; averageCarb=acb; averageProtein=ap; averageFat=af;
        }
        static FoodSummary of(List<FoodRow> rows, LocalDate day) {
            Map<LocalDate,List<FoodRow>> byDay = new LinkedHashMap<>();
            for (FoodRow row : rows) byDay.computeIfAbsent(row.date, ignored -> new ArrayList<>()).add(row);
            List<FoodRow> today = byDay.getOrDefault(day, List.of());
            return new FoodSummary(!today.isEmpty(), today.size(), byDay.size(), sum(today,"calories"), sum(today,"carb"),
                    sum(today,"protein"), sum(today,"fat"), average(byDay,"calories"), average(byDay,"carb"),
                    average(byDay,"protein"), average(byDay,"fat"));
        }
        private static BigDecimal sum(List<FoodRow> rows, String field) {
            if (rows.isEmpty()) return null; BigDecimal total=BigDecimal.ZERO;
            for (FoodRow row : rows) { BigDecimal value=value(row,field); if(value==null)return null; total=total.add(value); }
            return total;
        }
        private static BigDecimal average(Map<LocalDate,List<FoodRow>> days, String field) {
            if(days.isEmpty())return null; BigDecimal total=BigDecimal.ZERO;
            for(List<FoodRow> rows:days.values()){BigDecimal value=sum(rows,field);if(value==null)return null;total=total.add(value);}
            return total.divide(BigDecimal.valueOf(days.size()),1,RoundingMode.HALF_UP);
        }
        private static BigDecimal value(FoodRow row,String field){
            switch(field){case"calories":return row.calories;case"carb":return row.carb;case"protein":return row.protein;default:return row.fat;}
        }
    }
    private static final class ExerciseSummary {
        final boolean todayRecorded; final int recordedDays; final BigDecimal todayMinutes,totalMinutes;
        ExerciseSummary(boolean tr,int rd,BigDecimal tm,BigDecimal total){todayRecorded=tr;recordedDays=rd;todayMinutes=tm;totalMinutes=total;}
        static ExerciseSummary of(List<ExerciseRow> rows,LocalDate day){Set<LocalDate> days=new LinkedHashSet<>();BigDecimal today=BigDecimal.ZERO,total=BigDecimal.ZERO;int count=0;
            for(ExerciseRow row:rows){days.add(row.date);total=total.add(BigDecimal.valueOf(row.duration));if(row.date.equals(day)){today=today.add(BigDecimal.valueOf(row.duration));count++;}}
            return new ExerciseSummary(count>0,days.size(),count==0?null:today,total);}
    }

    private static JsonArray strings(Iterable<String> values){JsonArray out=new JsonArray();for(String value:values)out.add(value);return out;}
    private static List<String> idsFor(Map<String,String> evidence,String line){List<String> ids=new ArrayList<>();evidence.forEach((id,text)->{if(text.equals(line))ids.add(id);});return ids;}
    private static boolean same(BigDecimal expected, BigDecimal actual) {
        return expected == null ? actual == null : actual != null && expected.compareTo(actual) == 0;
    }
    private static boolean same(BigDecimal expected,double actual){return expected==null?!Double.isFinite(actual):Double.isFinite(actual)&&expected.compareTo(BigDecimal.valueOf(actual))==0;}
    private static String grams(BigDecimal value){return value==null?"미확인":plain(value)+"g";}
    private static String plain(BigDecimal value){return value.stripTrailingZeros().toPlainString();}
    private static String safeStatus(String value){return value!=null&&value.matches("[A-Z_]{1,48}")?value:"UNKNOWN";}
    private static String bounded(String value){String clean=value.replaceAll("[\\p{Cc}\\p{Cf}]"," ").strip();int count=clean.codePointCount(0,clean.length());return count<=80?clean:clean.substring(0,clean.offsetByCodePoints(0,80));}
    private static String requiredText(JsonObject value,String key){JsonElement item=value.get(key);if(item==null||!item.isJsonPrimitive()||!item.getAsJsonPrimitive().isString()||item.getAsString().isBlank())throw new IllegalArgumentException();return item.getAsString();}
    private static boolean bool(JsonObject value,String key){JsonElement item=value.get(key);if(item==null||!item.isJsonPrimitive()||!item.getAsJsonPrimitive().isBoolean())throw new IllegalArgumentException();return item.getAsBoolean();}
    private static long longValue(JsonObject value,String key){JsonElement item=value.get(key);if(item==null||!item.isJsonPrimitive()||!item.getAsJsonPrimitive().isNumber())throw new IllegalArgumentException();return item.getAsLong();}
    private static Integer integer(JsonObject value,String key,boolean nullable){JsonElement item=value.get(key);if(item==null||item.isJsonNull()){if(nullable)return null;throw new IllegalArgumentException();}if(!item.isJsonPrimitive()||!item.getAsJsonPrimitive().isNumber())throw new IllegalArgumentException();return item.getAsInt();}
    private static BigDecimal decimal(JsonObject value,String key,boolean nullable){JsonElement item=value.get(key);if(item==null||item.isJsonNull()){if(nullable)return null;throw new IllegalArgumentException();}if(!item.isJsonPrimitive()||!item.getAsJsonPrimitive().isNumber())throw new IllegalArgumentException();BigDecimal number=item.getAsBigDecimal();if(number.signum()<0)throw new IllegalArgumentException();return number;}
    private static String text(JsonObject value,String key){JsonElement item=value.get(key);if(item==null||!item.isJsonPrimitive()||!item.getAsJsonPrimitive().isString())unsafe();return item.getAsString();}
    private static boolean isBoolean(JsonElement item){return item!=null&&item.isJsonPrimitive()&&item.getAsJsonPrimitive().isBoolean();}
    private static boolean isNumber(JsonElement item){return item!=null&&item.isJsonPrimitive()&&item.getAsJsonPrimitive().isNumber();}
    private static void stringsOnly(JsonArray values,Set<String> allowed){if(values==null)unsafe();for(JsonElement value:values)if(!value.isJsonPrimitive()||!value.getAsJsonPrimitive().isString()||!allowed.contains(value.getAsString()))unsafe();}
    private static void unsafe(){throw new AssertionError("Evidence report contains a non-safe field");}
}
