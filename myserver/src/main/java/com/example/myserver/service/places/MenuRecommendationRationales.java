package com.example.myserver.service.places;

import com.example.myserver.dto.places.MenuComparisonResponse.Explanation;
import com.example.myserver.dto.places.NearbyRecommendationsResponse.ExerciseObservation;
import com.example.myserver.service.places.MenuComparisonInput.Menu;
import com.example.myserver.service.places.MenuComparisonInput.RationaleChoice;
import java.math.BigDecimal;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Closed, recomputable menu–record relationships. No database, provider, scoring or free model prose. */
final class MenuRecommendationRationales {
    private static final String PROTEIN = "PROTEIN_PLAN_PROGRESS";
    private static final String ACTIVITY = "ACTIVITY_PROTEIN_PLAN";
    private static final String CALORIES = "CALORIE_PLAN_FIT";
    private static final String ACTIVITY_CALORIES = "ACTIVITY_CALORIE_PLAN";
    private static final String VARIETY = "NAME_VARIETY";

    private MenuRecommendationRationales() {}

    static MenuComparisonInput enrich(MenuComparisonInput input) {
        var evidence = new ArrayList<>(input.evidence());
        evidence.removeIf(value -> "C_PROTEIN_PLAN".equals(value.id()));
        var target = proteinTarget(input);
        if (positive(target)) evidence.add(new MenuComparisonInput.Evidence("C_PROTEIN_PLAN", "",
                "앱의 하루 단백질 목표는 " + number(target) + " g이에요. 저장한 열량 목표에서 배분한 참고값이며 의학적 필요량은 아니에요."));
        var enriched = new MenuComparisonInput(input.savedDailyCalorieGoal(), input.today(), input.recent(),
                input.menus(), List.copyOf(evidence), input.recordContext(), input.weightGoalDirection(), null);
        return new MenuComparisonInput(enriched.savedDailyCalorieGoal(), enriched.today(), enriched.recent(),
                enriched.menus(), enriched.evidence(), enriched.recordContext(), enriched.weightGoalDirection(), choices(enriched));
    }

    /** At most two compact choices per menu; recomputed again before publishing a model selection. */
    static List<RationaleChoice> choices(MenuComparisonInput input) {
        List<RationaleChoice> result = new ArrayList<>();
        var available = input.evidence().stream().map(MenuComparisonInput.Evidence::id)
                .collect(java.util.stream.Collectors.toSet());
        for (var menu : input.menus()) {
            List<RationaleChoice> own = new ArrayList<>();
            if (proteinProgress(input, menu)) {
                boolean activity = todayExercise(input) != null;
                var ids = new ArrayList<>(List.of("C_COMPOSITION", "C_PROTEIN_PLAN", menu.optionId() + "_PROTEIN"));
                if (activity) ids.add("C_EXERCISES");
                add(own, available, menu, activity ? ACTIVITY : PROTEIN, ids);
            }
            if (calorieFit(input, menu)) {
                boolean activity = todayExercise(input) != null;
                var ids = new ArrayList<>(List.of("C_TODAY", "C_GOAL", menu.optionId() + "_CALORIES"));
                if (activity) ids.add("C_EXERCISES");
                add(own, available, menu, activity ? ACTIVITY_CALORIES : CALORIES, ids);
            }
            if (varietyFood(input, menu) != null) add(own, available, menu, VARIETY,
                    List.of("C_FOODS", menu.optionId() + "_NAME"));
            own.stream().limit(2).forEach(result::add);
        }
        return List.copyOf(result);
    }

    private static void add(List<RationaleChoice> result, Set<String> evidence, Menu menu, String type, List<String> required) {
        if (evidence.containsAll(required)) result.add(new RationaleChoice(menu.optionId() + "_R_" + type,
                menu.optionId(), type, List.copyOf(required), null));
    }

    static Explanation validateAndRender(MenuComparisonInput input, String optionId, String focus,
            String rationaleId, Set<String> selectedEvidence) {
        var current = choices(input).stream().filter(choice -> optionId.equals(choice.optionId())).toList();
        var menu = input.menus().stream().filter(value -> optionId.equals(value.optionId())).findFirst().orElseThrow();
        if (rationaleId == null) {
            if (!current.isEmpty()) invalid();
            return bounded(new Explanation("INFORMATION_LIMITED", "‘" + text(menu.officialName())
                    + "’ 메뉴의 확인된 정보는 볼 수 있지만, 지금 기록만으로 이 메뉴를 더 추천할 구체적인 근거는 부족해요.",
                    tradeoffs(menu)));
        }
        RationaleChoice choice = current.stream().filter(value -> rationaleId.equals(value.rationaleId())).findFirst().orElseThrow(MenuRecommendationRationales::failure);
        if (input.rationaleChoices() == null || !input.rationaleChoices().contains(choice)
                || !selectedEvidence.containsAll(choice.requiredEvidenceIds())) invalid();
        boolean compatible = switch (choice.type()) {
            case PROTEIN, ACTIVITY -> "PROTEIN".equals(focus);
            case CALORIES, ACTIVITY_CALORIES -> "CALORIES".equals(focus);
            case VARIETY -> "MENU_NAME".equals(focus) || "MENU_VARIETY".equals(focus);
            default -> false;
        };
        if (!compatible) invalid();
        String summary = switch (choice.type()) {
            case PROTEIN -> proteinSummary(input, menu, false);
            case ACTIVITY -> exerciseSummary(input) + proteinSummary(input, menu, true);
            case CALORIES -> calorieSummary(input, menu, false);
            case ACTIVITY_CALORIES -> exerciseSummary(input) + calorieSummary(input, menu, true);
            case VARIETY -> "살펴본 기록에 있는 ‘" + text(varietyFood(input, menu)) + "’ 메뉴 대신, 이름이 다른 ‘"
                    + text(menu.officialName()) + "’ 메뉴도 살펴보세요. 같은 이름의 메뉴를 피하고 싶을 때 고를 수 있는 대안이에요.";
            default -> throw failure();
        };
        var tradeoffs = new ArrayList<>(tradeoffs(menu));
        if (VARIETY.equals(choice.type())) tradeoffs.add(0, "이름만 다른 대안이에요. 재료나 영양 구성이 다른지는 확인되지 않았어요.");
        else if (ACTIVITY.equals(choice.type()) || ACTIVITY_CALORIES.equals(choice.type()))
            tradeoffs.add(0, "오늘 운동 기록 중 한 건을 참고했어요. 소모량은 섭취 목표에 더하지 않았고, 입력하지 않은 식사는 비교에 포함하지 않았어요.");
        else tradeoffs.add(0, "입력하지 않은 식사는 비교에 포함하지 않았어요. 남은 섭취 가능량이나 영양 충족 여부를 뜻하지는 않아요.");
        return bounded(new Explanation(choice.type(), summary, tradeoffs.stream().limit(3).toList()));
    }

    private static String proteinSummary(MenuComparisonInput input, Menu menu, boolean activity) {
        return (activity ? "운동량만큼 섭취 목표를 늘리기보다는, 아직 목표에 못 미친 단백질을 보탤 수 있는 ‘"
                : "오늘 기록한 단백질이 하루 목표보다 적어, 단백질을 보탤 수 있는 ‘")
                + text(menu.officialName()) + "’ 메뉴를 골랐어요. 이 메뉴의 단백질 " + number(menu.protein())
                + " g을 더하면 오늘 기록은 " + number(input.today().protein()) + " g에서 "
                + number(input.today().protein().add(menu.protein())) + " g이 돼요(하루 목표 " + number(proteinTarget(input)) + " g).";
    }

    private static String calorieSummary(MenuComparisonInput input, Menu menu, boolean activity) {
        return (activity ? "운동 소모량을 섭취 목표에 더하지 않고, 하루 섭취 목표 안에서 고를 수 있는 ‘"
                : "오늘 섭취 기록에 더해도 하루 목표를 넘지 않는 ‘")
                + text(menu.officialName()) + "’ 메뉴를 골랐어요. 이 메뉴의 열량 " + number(menu.calories())
                + " kcal를 더하면 오늘 섭취 기록은 " + input.today().calories() + " kcal에서 "
                + number(BigDecimal.valueOf(input.today().calories()).add(menu.calories())) + " kcal가 돼요. 하루 섭취 목표는 "
                + input.savedDailyCalorieGoal() + " kcal예요.";
    }

    private static String exerciseSummary(MenuComparisonInput input) {
        var exercise = todayExercise(input);
        if (exercise == null) throw failure();
        String prefix = "오늘 기록한 ‘" + text(exercise.exerciseName()) + "’ " + exercise.durationMinutes() + "분의 ";
        if (exercise.caloriesBurned() == null || exercise.caloriesBurned() < 0)
            return "오늘 ‘" + text(exercise.exerciseName()) + "’ " + exercise.durationMinutes()
                    + "분을 기록했어요. 소모 칼로리는 기록되지 않았어요. ";
        if (exercise.caloriesBurned() == 0) return prefix + "소모량은 0 kcal로 기록돼 있어요. ";
        return prefix + "예상 소모량은 약 " + exercise.caloriesBurned() + " kcal예요. ";
    }

    private static boolean proteinProgress(MenuComparisonInput input, Menu menu) {
        if (!numeric(menu) || input.today() == null || !input.today().foodRecorded() || input.today().recordCount() <= 0
                || !nonnegative(input.today().protein()) || !positive(menu.protein()) || !positive(proteinTarget(input))) return false;
        BigDecimal target = proteinTarget(input), current = input.today().protein();
        return current.compareTo(target) < 0 && current.add(menu.protein()).compareTo(target) <= 0;
    }
    private static boolean calorieFit(MenuComparisonInput input, Menu menu) {
        if (!numeric(menu) || input.today() == null || !input.today().foodRecorded() || input.today().recordCount() <= 0
                || input.today().calories() == null || input.today().calories() < 0 || !positive(menu.calories())
                || input.savedDailyCalorieGoal() == null || input.savedDailyCalorieGoal() <= 0) return false;
        var goal = BigDecimal.valueOf(input.savedDailyCalorieGoal());
        var current = BigDecimal.valueOf(input.today().calories());
        return current.compareTo(goal) < 0 && current.add(menu.calories()).compareTo(goal) <= 0;
    }
    private static BigDecimal proteinTarget(MenuComparisonInput input) {
        return input.recordContext() == null || input.recordContext().targets() == null ? null : input.recordContext().targets().proteinGrams();
    }
    private static ExerciseObservation todayExercise(MenuComparisonInput input) {
        if (input.recordContext() == null || input.recordContext().exerciseRecords() == null) return null;
        // The evidence builder exposes the first four valid today rows; this is the first of that same list.
        return input.recordContext().exerciseRecords().stream().filter(java.util.Objects::nonNull)
                .filter(value -> value.daysAgo() == 0 && !text(value.exerciseName()).isBlank()
                        && value.durationMinutes() != null && value.durationMinutes() > 0)
                .limit(4).findFirst().orElse(null);
    }
    private static String varietyFood(MenuComparisonInput input, Menu menu) {
        if (input.recordContext() == null || input.recordContext().foodRecords() == null || normalized(menu.officialName()).isEmpty()) return null;
        var foods = input.recordContext().foodRecords();
        if (foods.stream().anyMatch(value -> normalized(value.foodName()).equals(normalized(menu.officialName())))) return null;
        return foods.stream().map(value -> value.foodName()).filter(value -> !normalized(value).isEmpty()).findFirst().orElse(null);
    }
    private static boolean numeric(Menu menu) {
        return "NUTRITION_AVAILABLE".equals(menu.comparisonMode()) && menu.portion() != null && !menu.portion().isBlank();
    }
    private static List<String> tradeoffs(Menu menu) {
        var result = new ArrayList<String>();
        if (!numeric(menu)) result.add("분량이나 영양정보가 확인되지 않아 수치로 비교하지 않았어요.");
        else if (menu.calories() == null || menu.carbohydrate() == null || menu.protein() == null || menu.fat() == null)
            result.add("미공개 영양정보는 비교에서 제외했어요. 확인된 수치만 참고해 주세요.");
        else result.add("공식 제공량 기준이에요. 주문량이나 추가 구성에 따라 실제 섭취량은 달라질 수 있어요.");
        if ("BRAND_STANDARD".equals(menu.menuScope())) result.add("브랜드 공식 표준 정보이며 지점 별로 메뉴가 상이할 수 있습니다.");
        return List.copyOf(result);
    }
    private static Explanation bounded(Explanation result) {
        if (result.summary().length() > 500 || result.tradeoffs().size() > 3
                || result.tradeoffs().stream().anyMatch(value -> value.length() > 300)) invalid();
        return result;
    }
    private static boolean positive(BigDecimal value) { return value != null && value.signum() > 0; }
    private static boolean nonnegative(BigDecimal value) { return value != null && value.signum() >= 0; }
    private static String number(BigDecimal value) { return value.stripTrailingZeros().toPlainString(); }
    private static String normalized(String value) {
        return value == null ? "" : Normalizer.normalize(value, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]", "");
    }
    private static String text(String value) {
        String cleaned = value == null ? "" : value.replaceAll("[\\p{Cc}\\p{Cf}]", " ").replaceAll("\\s+", " ").strip();
        return cleaned.codePointCount(0, cleaned.length()) <= 80 ? cleaned : cleaned.substring(0, cleaned.offsetByCodePoints(0, 79)) + "…";
    }
    private static IllegalArgumentException failure() { return new IllegalArgumentException("Unverified menu relationship"); }
    private static void invalid() { throw failure(); }
}
