package com.example.myserver.service.places;

import com.example.myserver.dto.places.MenuComparisonResponse.Explanation;
import com.example.myserver.dto.places.NearbyRecommendationsResponse.ExerciseObservation;
import com.example.myserver.dto.places.NearbyRecommendationsResponse.PreviousDayContext;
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
    private static final String PREVIOUS_PROTEIN = "PREVIOUS_DAY_PROTEIN_PLAN";
    private static final String PREVIOUS_VARIETY = "PREVIOUS_DAY_VARIETY";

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
                if (previousProteinProgress(input, menu) && available.contains("C_PREVIOUS_DAY")) {
                    add(own, available, menu, PREVIOUS_PROTEIN,
                            List.of("C_COMPOSITION", "C_PREVIOUS_DAY", "C_PROTEIN_PLAN", menu.optionId() + "_PROTEIN"));
                } else {
                    boolean activity = contextExercise(input) != null;
                    var ids = new ArrayList<>(List.of("C_COMPOSITION", "C_PROTEIN_PLAN", menu.optionId() + "_PROTEIN"));
                    if (activity) ids.add(exerciseEvidence(input));
                    add(own, available, menu, activity ? ACTIVITY : PROTEIN, ids);
                }
            }
            if (calorieFit(input, menu)) {
                boolean activity = contextExercise(input) != null;
                var ids = new ArrayList<>(List.of("C_TODAY", "C_GOAL", menu.optionId() + "_CALORIES"));
                if (activity) ids.add(exerciseEvidence(input));
                add(own, available, menu, activity ? ACTIVITY_CALORIES : CALORIES, ids);
            }
            if (previousVarietyFood(input, menu) != null && available.contains("C_PREVIOUS_DAY"))
                add(own, available, menu, PREVIOUS_VARIETY, List.of("C_PREVIOUS_DAY", menu.optionId() + "_NAME"));
            else if (varietyFood(input, menu) != null) add(own, available, menu, VARIETY,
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
        var menu = input.menus().stream().filter(value -> optionId.equals(value.optionId())).findFirst()
                .orElseThrow(() -> failure(DiningAiDiagnostics.Reason.RATIONALE_REFERENCE));
        if (rationaleId == null) {
            if (!current.isEmpty()) invalid(DiningAiDiagnostics.Reason.RATIONALE_REQUIRED);
            return bounded(new Explanation("INFORMATION_LIMITED", "확인된 메뉴 정보는 있지만, 개인화 추천 근거는 아직 충분하지 않아요.",
                    tradeoffs(menu), List.of("현재 기록과 확인된 메뉴 정보만으로는 이 메뉴를 더 추천할 구체적인 근거가 부족해요.")));
        }
        RationaleChoice choice = current.stream().filter(value -> rationaleId.equals(value.rationaleId())).findFirst()
                .orElseThrow(() -> failure(DiningAiDiagnostics.Reason.RATIONALE_REFERENCE));
        if (input.rationaleChoices() == null || !input.rationaleChoices().contains(choice))
            invalid(DiningAiDiagnostics.Reason.RATIONALE_REFERENCE);
        if (!selectedEvidence.containsAll(choice.requiredEvidenceIds())) invalid(DiningAiDiagnostics.Reason.RATIONALE_EVIDENCE);
        boolean compatible = switch (choice.type()) {
            case PROTEIN, ACTIVITY, PREVIOUS_PROTEIN -> "PROTEIN".equals(focus);
            case CALORIES, ACTIVITY_CALORIES -> "CALORIES".equals(focus);
            case VARIETY, PREVIOUS_VARIETY -> "MENU_NAME".equals(focus) || "MENU_VARIETY".equals(focus);
            default -> false;
        };
        if (!compatible) invalid(DiningAiDiagnostics.Reason.RATIONALE_FOCUS);
        boolean previousActivity = contextExercise(input) != null && contextExercise(input).daysAgo() == 1;
        String summary = switch (choice.type()) {
            case PROTEIN -> "오늘 식사에 단백질을 보태면서 하루 목표를 맞추기 좋은 메뉴예요.";
            case ACTIVITY -> previousActivity
                    ? "어제 운동 기록도 살펴보고, 오늘은 단백질을 보탤 수 있는 메뉴를 골랐어요."
                    : "운동한 오늘, 하루 목표 안에서 단백질을 보탤 수 있는 메뉴를 골랐어요.";
            case CALORIES -> "오늘 섭취 기록과 비교해, 하루 목표 안에서 고를 수 있는 메뉴예요.";
            case ACTIVITY_CALORIES -> previousActivity
                    ? "어제 운동과 오늘 식사 기록을 살펴보고, 하루 섭취 목표에 맞춰 골랐어요."
                    : "오늘 운동과 식사 기록을 함께 살펴보고, 하루 섭취 목표에 맞춰 골랐어요.";
            case PREVIOUS_PROTEIN -> "어제와 오늘 식사 기록을 살펴보고, 단백질을 보탤 수 있는 메뉴를 골랐어요.";
            case VARIETY -> "최근 식사 기록을 참고해, 다른 메뉴도 골라봤어요.";
            case PREVIOUS_VARIETY -> "어제 식사 기록을 참고해, 다른 메뉴도 골라봤어요.";
            default -> throw failure(DiningAiDiagnostics.Reason.RATIONALE_REFERENCE);
        };
        var details = new ArrayList<String>();
        switch (choice.type()) {
            case PROTEIN -> details.add(proteinDetail(input, menu));
            case ACTIVITY -> {
                details.add(exerciseDetail(contextExercise(input)));
                details.add(proteinDetail(input, menu));
            }
            case CALORIES -> details.add(calorieDetail(input, menu));
            case ACTIVITY_CALORIES -> {
                details.add(exerciseDetail(contextExercise(input)));
                details.add(calorieDetail(input, menu));
            }
            case PREVIOUS_PROTEIN -> {
                details.add("어제 식사 기록의 단백질은 " + number(previousDay(input).protein())
                        + " g으로, 하루 목표 " + number(proteinTarget(input)) + " g보다 적었어요.");
                details.add(proteinDetail(input, menu));
                if (previousExercise(input) != null) details.add(exerciseDetail(previousExercise(input)));
            }
            case VARIETY -> details.add("살펴본 식사 기록에는 ‘" + text(varietyFood(input, menu))
                    + "’ 메뉴가 있어요. ‘" + text(menu.officialName()) + "’ 메뉴는 살펴본 목록의 메뉴와 이름이 달라요.");
            case PREVIOUS_VARIETY -> {
                details.add("살펴본 어제 식사 기록에는 ‘" + text(previousVarietyFood(input, menu))
                        + "’ 메뉴가 있어요. ‘" + text(menu.officialName()) + "’ 메뉴는 살펴본 목록의 메뉴와 이름이 달라요.");
                if (previousExercise(input) != null) details.add(exerciseDetail(previousExercise(input)));
            }
            default -> throw failure(DiningAiDiagnostics.Reason.RATIONALE_REFERENCE);
        }
        var tradeoffs = new ArrayList<>(tradeoffs(menu));
        if (VARIETY.equals(choice.type()) || PREVIOUS_VARIETY.equals(choice.type()))
            tradeoffs.add(0, "이름만 다른 대안이에요. 재료나 영양 구성이 다른지는 확인되지 않았어요.");
        else if (PREVIOUS_PROTEIN.equals(choice.type()))
            tradeoffs.add(0, "어제와 오늘의 기록을 따로 참고했어요. 어제 기록을 오늘 섭취량에 더하거나 보충해야 할 양으로 계산하지 않았어요.");
        else if (ACTIVITY.equals(choice.type()) || ACTIVITY_CALORIES.equals(choice.type()))
            tradeoffs.add(0, (previousActivity ? "어제" : "오늘") + " 운동 기록 중 한 건을 참고했어요. 소모량은 섭취 목표에 더하지 않았고, 입력하지 않은 식사는 비교에 포함하지 않았어요.");
        else tradeoffs.add(0, "입력하지 않은 식사는 비교에 포함하지 않았어요. 남은 섭취 가능량이나 영양 충족 여부를 뜻하지는 않아요.");
        return bounded(new Explanation(choice.type(), summary, tradeoffs.stream().limit(3).toList(), List.copyOf(details)));
    }

    private static String proteinDetail(MenuComparisonInput input, Menu menu) {
        return "‘" + text(menu.officialName()) + "’ 메뉴의 단백질 " + number(menu.protein())
                + " g을 더하면 오늘 기록은 " + number(input.today().protein()) + " g에서 "
                + number(input.today().protein().add(menu.protein())) + " g이 돼요(하루 목표 " + number(proteinTarget(input)) + " g).";
    }

    private static String calorieDetail(MenuComparisonInput input, Menu menu) {
        return "‘" + text(menu.officialName()) + "’ 메뉴의 열량 " + number(menu.calories())
                + " kcal를 더하면 오늘 섭취 기록은 " + input.today().calories() + " kcal에서 "
                + number(BigDecimal.valueOf(input.today().calories()).add(menu.calories())) + " kcal가 돼요. 하루 섭취 목표는 "
                + input.savedDailyCalorieGoal() + " kcal예요.";
    }

    private static String exerciseDetail(ExerciseObservation exercise) {
        if (exercise == null) throw failure(DiningAiDiagnostics.Reason.RATIONALE_REFERENCE);
        String day = exercise.daysAgo() == 1 ? "어제" : "오늘";
        String prefix = day + " 기록한 ‘" + text(exercise.exerciseName()) + "’ " + exercise.durationMinutes() + "분의 ";
        if (exercise.caloriesBurned() == null || exercise.caloriesBurned() < 0)
            return day + " ‘" + text(exercise.exerciseName()) + "’ " + exercise.durationMinutes()
                    + "분을 기록했어요. 소모 칼로리는 기록되지 않았어요.";
        if (exercise.caloriesBurned() == 0) return prefix + "소모량은 0 kcal로 기록돼 있어요.";
        return prefix + "예상 소모량은 약 " + exercise.caloriesBurned() + " kcal예요.";
    }

    private static boolean proteinProgress(MenuComparisonInput input, Menu menu) {
        if (!numeric(menu) || input.today() == null || !input.today().foodRecorded() || input.today().recordCount() <= 0
                || !nonnegative(input.today().protein()) || !positive(menu.protein()) || !positive(proteinTarget(input))) return false;
        BigDecimal target = proteinTarget(input), current = input.today().protein();
        return current.compareTo(target) < 0 && current.add(menu.protein()).compareTo(target) <= 0;
    }
    private static boolean previousProteinProgress(MenuComparisonInput input, Menu menu) {
        var previous = previousDay(input);
        return proteinProgress(input, menu) && previous != null && previous.foodRecorded()
                && previous.foodRecordCount() > 0 && nonnegative(previous.protein())
                && previous.protein().compareTo(proteinTarget(input)) < 0;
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
    private static ExerciseObservation contextExercise(MenuComparisonInput input) {
        var today = todayExercise(input);
        return today == null ? previousExercise(input) : today;
    }
    private static String exerciseEvidence(MenuComparisonInput input) {
        return todayExercise(input) == null ? "C_PREVIOUS_DAY" : "C_EXERCISES";
    }
    private static ExerciseObservation todayExercise(MenuComparisonInput input) {
        if (input.recordContext() == null || input.recordContext().exerciseRecords() == null) return null;
        // The evidence builder exposes the first four valid today rows; this is the first of that same list.
        return firstExercise(input.recordContext().exerciseRecords(), 0);
    }
    private static ExerciseObservation previousExercise(MenuComparisonInput input) {
        var previous = previousDay(input);
        return previous == null || !previous.exerciseRecorded() || previous.exerciseRecordCount() <= 0
                ? null : firstExercise(previous.exerciseRecords(), 1);
    }
    private static ExerciseObservation firstExercise(List<ExerciseObservation> records, int day) {
        if (records == null) return null;
        return records.stream().filter(java.util.Objects::nonNull)
                .filter(value -> value.daysAgo() == day && !text(value.exerciseName()).isBlank()
                        && value.durationMinutes() != null && value.durationMinutes() > 0)
                .limit(4).findFirst().orElse(null);
    }
    private static PreviousDayContext previousDay(MenuComparisonInput input) {
        return input.recordContext() == null ? null : input.recordContext().previousDay();
    }
    private static String previousVarietyFood(MenuComparisonInput input, Menu menu) {
        var previous = previousDay(input);
        if (previous == null || !previous.foodRecorded() || previous.foodRecordCount() <= 0 || previous.foodRecords() == null
                || normalized(menu.officialName()).isEmpty()) return null;
        var foods = previous.foodRecords().stream().filter(java.util.Objects::nonNull).filter(value -> value.daysAgo() == 1).limit(4).toList();
        if (foods.stream().anyMatch(value -> normalized(value.foodName()).equals(normalized(menu.officialName())))) return null;
        return foods.stream().map(value -> value.foodName()).filter(value -> !normalized(value).isEmpty()).findFirst().orElse(null);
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
        if (result.summary().codePointCount(0, result.summary().length()) > 120 || result.tradeoffs().size() > 3
                || result.tradeoffs().stream().anyMatch(value -> value.codePointCount(0, value.length()) > 300)
                || result.details() == null || result.details().size() > 4
                || result.details().stream().anyMatch(value -> value.codePointCount(0, value.length()) > 500))
            invalid(DiningAiDiagnostics.Reason.EXPLANATION_LIMIT);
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
    private static DiningAiDiagnostics.ValidationFailure failure(DiningAiDiagnostics.Reason reason) {
        return DiningAiDiagnostics.validation(reason);
    }
    private static void invalid(DiningAiDiagnostics.Reason reason) { throw failure(reason); }
}
