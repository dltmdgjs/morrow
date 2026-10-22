package com.daniel.health.morrow;

import com.daniel.health.morrow.ui.MenuNutritionDetailsSheet;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Local presentation only. Never parses facts from prose or changes recommendation decisions. */
final class MenuDetailContent {
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final BigDecimal MAX_VALUE = new BigDecimal("1000000");
    private static final List<String> KEYS = Arrays.asList("calories", "carbohydrate", "protein", "fat");
    private static final List<String> NUMERIC_TYPES = Arrays.asList("PROTEIN_PLAN_PROGRESS", "ACTIVITY_PROTEIN_PLAN",
            "PREVIOUS_DAY_PROTEIN_PLAN", "CALORIE_PLAN_FIT", "ACTIVITY_CALORIE_PLAN");

    private MenuDetailContent() {}

    static MenuNutritionDetailsSheet.Model create(boolean automatic, NearbyRestaurantsActivity.Personalization context,
            NearbyRestaurantsActivity.Menu menu, NearbyRestaurantsActivity.MenuComparisonRanking ranking) {
        String name = compact(menu == null ? "메뉴 정보" : menu.name, 100);
        String portion = menu == null || !"KNOWN".equals(menu.portionStatus) || menu.portion.isEmpty()
                ? "분량 미공개" : compact(menu.portion, 100);
        String type = ranking == null || ranking.explanation == null ? "" : ranking.explanation.type;
        String summary = ranking == null || ranking.explanation == null
                ? "확인된 메뉴 정보를 살펴보세요." : compact(ranking.explanation.summary, 120);
        String evidence = ranking == null ? "" : ranking.detailText();
        List<MenuNutritionDetailsSheet.Row> rows = new ArrayList<>();
        List<String> highlights = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        boolean sameSnapshot = automatic && validSnapshot(context);
        boolean linked = menu != null && ranking != null && !menu.comparisonRef.isEmpty()
                && menu.comparisonRef.equals(ranking.comparisonRef) && menu.eligibleComparisonRef();
        boolean numeric = sameSnapshot && linked && "NUTRITION".equals(ranking.comparisonBasis)
                && NUMERIC_TYPES.contains(type) && "KNOWN".equals(menu.portionStatus) && !menu.portion.isEmpty()
                && menu.hasPublishedNutrition();
        if (numeric) {
            List<String> order = type.contains("PROTEIN") ? Arrays.asList("protein", "calories", "carbohydrate", "fat") : KEYS;
            JsonObject targets = object(context.detailContext, "targets");
            for (String key : order) {
                BigDecimal published = menuValue(menu, key);
                if (published == null) continue;
                BigDecimal recorded = recordedValue(context, key);
                BigDecimal projected = recorded == null ? null : recorded.add(published);
                BigDecimal previous = "protein".equals(key) && "PREVIOUS_DAY_PROTEIN_PLAN".equals(type)
                        ? previousProtein(context.detailContext) : null;
                rows.add(new MenuNutritionDetailsSheet.Row(key, label(key), "calories".equals(key) ? "kcal" : "g",
                        recorded, published, projected, target(targets, key), previous));
            }
        }
        boolean activity = false;
        boolean previous = type.startsWith("PREVIOUS_DAY_");
        if (sameSnapshot && linked) {
            String line = exerciseHighlight(context.detailContext, type);
            if (!line.isEmpty()) { highlights.add(line); activity = true; }
        }
        if (!rows.isEmpty()) {
            String missing = unpublished(menu);
            String recordNote = hasRecordedFood(context)
                    ? "기록한 식사만 비교했어요. 미기록 식사는 포함하지 않았어요."
                    : "오늘 식사 기록이 없어 합계는 표시하지 않았어요.";
            if (!missing.isEmpty()) recordNote += " " + missing + "은 미공개예요.";
            else if (rows.stream().anyMatch(row -> row.recorded == null)) recordNote += " 미확인 수치는 합산하지 않았어요.";
            notes.add(recordNote);
        } else if ("MENU_NAME".equals(ranking == null ? "" : ranking.comparisonBasis)
                || "NAME_VARIETY".equals(type) || "PREVIOUS_DAY_VARIETY".equals(type)) {
            notes.add("메뉴명 기준이에요. 영양값·재료·알레르기 안전성은 확인되지 않았어요.");
        } else if (ranking == null || ranking.explanation == null)
            notes.add("원래 비교 근거는 ‘자세한 근거’에서 볼 수 있어요.");
        else if (!automatic) notes.add("수동 비교 설명은 ‘자세한 근거’에서 볼 수 있어요.");
        else notes.add("분량·목표·기록이 확인되지 않아 수치 비교를 생략했어요.");
        if (previous && sameSnapshot && linked && activity)
            notes.add("어제 섭취량은 오늘 합계와 별개예요. 운동 소모량은 추가 섭취 허용량이 아니에요.");
        else if (previous && sameSnapshot && linked) notes.add("어제 섭취량은 오늘 합계와 별개예요.");
        else if (activity) notes.add("운동 소모량은 추가 섭취 허용량이 아니에요.");
        if (menu != null) {
            String scope = "KNOWN".equals(menu.portionStatus) && !menu.portion.isEmpty()
                    ? menu.brandStandard() ? "공식 기본 분량 기준이에요. 구성·지점에 따라 달라질 수 있어요."
                        : "공식 기본 분량 기준이에요. 구성에 따라 달라질 수 있어요."
                    : menu.brandStandard() ? "분량 미공개로 수치 비교는 생략했어요. 지점별 메뉴는 다를 수 있어요."
                        : "분량 미공개로 수치 비교는 생략했어요.";
            notes.add(scope);
        }
        notes.add("앱 목표는 참고값이며 진단·처방이 아니에요.");
        return new MenuNutritionDetailsSheet.Model(name, portion, summary, Collections.unmodifiableList(rows),
                Collections.unmodifiableList(highlights), Collections.unmodifiableList(notes), evidence);
    }

    private static boolean validSnapshot(NearbyRestaurantsActivity.Personalization context) {
        if (context == null || !"READY".equals(context.status) || !finitePositive(context.dailyCalorieGoal)
                || context.dailyCalorieGoal < 1200 || context.dailyCalorieGoal > 5000
                || context.dailyCalorieGoal != Math.rint(context.dailyCalorieGoal)) return false;
        try {
            if (!LocalDate.now(SEOUL).equals(LocalDate.parse(context.asOfDate))) return false;
            JsonObject targets = object(context.detailContext, "targets");
            if (!"SAVED_CALORIE_GOAL_PLAN".equals(text(targets, "basis"))) return false;
            BigDecimal calories = target(targets, "calories");
            if (calories == null || calories.compareTo(BigDecimal.valueOf(context.dailyCalorieGoal)) != 0) return false;
            for (String key : KEYS) if (target(targets, key) == null || target(targets, key).signum() <= 0) return false;
            for (String key : Arrays.asList("carbohydrate", "protein", "fat")) {
                String share = "carbohydrate".equals(key) ? "0.50" : "protein".equals(key) ? "0.20" : "0.30";
                int caloriesPerGram = "fat".equals(key) ? 9 : 4;
                BigDecimal expected = calories.multiply(new BigDecimal(share))
                        .divide(BigDecimal.valueOf(caloriesPerGram), 1, RoundingMode.HALF_UP);
                if (target(targets, key).compareTo(expected) != 0) return false;
            }
            return true;
        } catch (RuntimeException malformed) { return false; }
    }

    private static BigDecimal target(JsonObject targets, String key) {
        return rawNumber(targets, "calories".equals(key) ? "calories" : key + "Grams");
    }

    private static BigDecimal previousProtein(JsonObject context) {
        JsonObject day = object(context, "previousDay");
        return isTrue(day, "foodRecorded") && positiveInteger(day, "foodRecordCount", 1000000) ? rawNumber(day, "protein") : null;
    }

    private static BigDecimal recordedValue(NearbyRestaurantsActivity.Personalization context, String key) {
        if (!hasRecordedFood(context)) return null;
        switch (key) {
            case "calories": return number(context.today.calories);
            case "carbohydrate": return number(context.today.carbohydrate);
            case "protein": return number(context.today.protein);
            case "fat": return number(context.today.fat);
            default: return null;
        }
    }

    private static boolean hasRecordedFood(NearbyRestaurantsActivity.Personalization context) {
        return context != null && context.today != null && Boolean.TRUE.equals(context.today.foodRecorded)
                && finitePositive(context.today.foodRecordCount) && context.today.foodRecordCount <= 1000000
                && context.today.foodRecordCount == Math.rint(context.today.foodRecordCount);
    }

    private static BigDecimal menuValue(NearbyRestaurantsActivity.Menu menu, String key) {
        switch (key) {
            case "calories": return number(menu.calories);
            case "carbohydrate": return number(menu.carbohydrate);
            case "protein": return number(menu.protein);
            case "fat": return number(menu.fat);
            default: return null;
        }
    }

    private static String unpublished(NearbyRestaurantsActivity.Menu menu) {
        List<String> labels = new ArrayList<>();
        for (String key : KEYS) if (menuValue(menu, key) == null) labels.add(label(key));
        return String.join("·", labels);
    }

    private static String label(String key) {
        switch (key) {
            case "calories": return "열량";
            case "carbohydrate": return "탄수화물";
            case "protein": return "단백질";
            case "fat": return "지방";
            default: return "";
        }
    }

    private static String exerciseHighlight(JsonObject context, String type) {
        JsonObject exercise = null;
        int day = 0;
        if ("ACTIVITY_PROTEIN_PLAN".equals(type) || "ACTIVITY_CALORIE_PLAN".equals(type)) {
            exercise = firstExercise(context, 0, 12);
            if (exercise == null) { day = 1; exercise = previousExercise(context); }
        } else if ("PREVIOUS_DAY_PROTEIN_PLAN".equals(type) || "PREVIOUS_DAY_VARIETY".equals(type)) {
            day = 1; exercise = previousExercise(context);
        }
        if (exercise == null) return "";
        BigDecimal minutes = rawNumber(exercise, "durationMinutes"), burn = rawNumber(exercise, "caloriesBurned");
        return (day == 1 ? "어제 " : "오늘 ") + compact(text(exercise, "exerciseName"), 48) + " " + plain(minutes)
                + "분 · " + (burn == null ? "소모량 미기록" : burn.signum() == 0 ? "소모량 0 kcal 기록" : "예상 " + plain(burn) + " kcal");
    }

    private static JsonObject previousExercise(JsonObject context) {
        JsonObject previous = object(context, "previousDay");
        return isTrue(previous, "exerciseRecorded") && positiveInteger(previous, "exerciseRecordCount", 1000000)
                ? firstExercise(previous, 1, 4) : null;
    }

    private static JsonObject firstExercise(JsonObject context, int daysAgo, int maximum) {
        JsonElement supplied = context == null ? null : context.get("exerciseRecords");
        if (supplied == null || !supplied.isJsonArray()) return null;
        JsonArray rows = supplied.getAsJsonArray();
        if (rows.size() > maximum) return null;
        for (JsonElement row : rows) {
            if (!row.isJsonObject()) continue;
            JsonObject exercise = row.getAsJsonObject();
            BigDecimal day = rawNumber(exercise, "daysAgo");
            if (day != null && day.compareTo(BigDecimal.valueOf(daysAgo)) == 0 && !text(exercise, "exerciseName").isEmpty()
                    && positiveInteger(exercise, "durationMinutes", 1440)) return exercise;
        }
        return null;
    }

    private static boolean positiveInteger(JsonObject data, String key, int maximum) {
        BigDecimal value = rawNumber(data, key);
        return value != null && value.signum() > 0 && value.stripTrailingZeros().scale() <= 0
                && value.compareTo(BigDecimal.valueOf(maximum)) <= 0;
    }

    private static BigDecimal rawNumber(JsonObject data, String key) {
        JsonElement supplied = data == null ? null : data.get(key);
        if (supplied == null || !supplied.isJsonPrimitive() || !supplied.getAsJsonPrimitive().isNumber()) return null;
        try {
            return boundedNumber(supplied.getAsBigDecimal());
        } catch (RuntimeException invalid) { return null; }
    }

    private static BigDecimal number(double value) {
        return Double.isFinite(value) && value >= 0 ? boundedNumber(BigDecimal.valueOf(value)) : null;
    }
    private static BigDecimal boundedNumber(BigDecimal value) {
        BigDecimal normalized = value.stripTrailingZeros();
        return normalized.signum() < 0 || normalized.compareTo(MAX_VALUE) > 0 || normalized.precision() > 18
                || Math.abs((long) normalized.scale()) > 8 ? null : normalized;
    }
    private static boolean finitePositive(double value) { return Double.isFinite(value) && value > 0; }
    private static String plain(BigDecimal value) { return value.stripTrailingZeros().toPlainString(); }
    private static JsonObject object(JsonObject data, String key) {
        JsonElement supplied = data == null ? null : data.get(key);
        return supplied != null && supplied.isJsonObject() ? supplied.getAsJsonObject() : null;
    }
    private static String text(JsonObject data, String key) {
        JsonElement supplied = data == null ? null : data.get(key);
        return supplied != null && supplied.isJsonPrimitive() && supplied.getAsJsonPrimitive().isString()
                ? supplied.getAsString().replaceAll("[\\p{Cc}\\p{Cf}]", " ").replaceAll("\\s+", " ").trim() : "";
    }
    private static boolean isTrue(JsonObject data, String key) {
        JsonElement supplied = data == null ? null : data.get(key);
        return supplied != null && supplied.isJsonPrimitive() && supplied.getAsJsonPrimitive().isBoolean() && supplied.getAsBoolean();
    }
    private static String compact(String supplied, int maximum) {
        String value = supplied == null ? "" : supplied.replaceAll("[\\p{Cc}\\p{Cf}]", " ").replaceAll("\\s+", " ").trim();
        return value.codePointCount(0, value.length()) <= maximum ? value : value.substring(0, value.offsetByCodePoints(0, maximum - 1)) + "…";
    }
}
