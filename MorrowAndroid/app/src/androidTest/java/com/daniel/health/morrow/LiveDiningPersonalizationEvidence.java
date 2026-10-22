package com.daniel.health.morrow;

import android.os.SystemClock;
import com.daniel.health.morrow.remote.ApiError;
import com.daniel.health.morrow.remote.HealthGateway;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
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
            "C_COMPOSITION", "C_FOODS", "C_EXERCISES", "C_WEIGHT_GOAL");
    private static final Set<String> GOAL_IDS = Set.of("SAVED_GOAL", "WEIGHT_LOSS_GOAL",
            "WEIGHT_GAIN_GOAL", "WEIGHT_MAINTAIN_GOAL", "C_GOAL", "C_WEIGHT_GOAL");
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

    private LiveDiningPersonalizationEvidence(LocalDate day, Integer goal, String expectedStatus,
            BigDecimal latestWeight, BigDecimal goalWeight, FoodSummary food, ExerciseSummary exercise,
            Map<String, String> mealEvidence, Map<String, String> menuEvidence) {
        this.day = day; this.goal = goal; this.expectedStatus = expectedStatus;
        this.latestWeight = latestWeight; this.goalWeight = goalWeight;
        this.food = food; this.exercise = exercise;
        this.mealEvidence = Collections.unmodifiableMap(new LinkedHashMap<>(mealEvidence));
        this.menuEvidence = Collections.unmodifiableMap(new LinkedHashMap<>(menuEvidence));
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
            return new LiveDiningPersonalizationEvidence(day, goal, status, latest, target, food, exercise, meal, menu);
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
        String todayExercises = exerciseNames(exercises);
        if (!todayExercises.isEmpty()) out.put("C_EXERCISES", "오늘 기록한 운동: " + todayExercises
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
                    integer(row, "duration", false), end));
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
        final LocalDate date, end; final long id; final String name; final int duration;
        ExerciseRow(LocalDate date, long id, String name, int duration, LocalDate end) {
            this.date=date; this.id=id; this.name=name; this.duration=duration; this.end=end;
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
