package com.example.myserver.service.chatguard;

import com.example.myserver.dto.chat.ChatPresentationResponse.RecordInsight;
import com.example.myserver.dto.chat.tool.RecordAnalysisToolResult;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/** Read-only analysis envelope: facts and arithmetic are server owned; prose is model selected. */
public final class RecordAnalysisEvidence {
    public record Fact(String id, String text) { }
    public record Input(RecordAnalysisToolResult record, List<Fact> approvedEvidence, boolean sparse) { }
    private final RecordAnalysisToolResult data;
    private final List<Fact> facts = new ArrayList<>();
    private final List<String> notes = new ArrayList<>();

    public RecordAnalysisEvidence(RecordAnalysisToolResult data) {
        this.data = java.util.Objects.requireNonNull(data);
        var context = data.context();
        // Balanced bounded examples, not the latest raw rows interpreted as complete habits.
        if (context != null) {
            Map<String, LinkedHashSet<String>> meals = new LinkedHashMap<>();
            for (var food : context.foodObservations()) {
                String name = clean(food.name());
                if (name.isBlank()) continue;
                String key = food.date() + " " + meal(food.mealType());
                meals.computeIfAbsent(key, ignored -> new LinkedHashSet<>()).add(name);
            }
            meals.entrySet().stream().limit(6).forEach(entry -> add(entry.getKey() + " 기록: "
                    + String.join(", ", entry.getValue().stream().limit(3).toList()) + "."));
            context.exerciseObservations().stream().limit(6).forEach(exercise -> add(exercise.date() + " 운동 기록: "
                    + (clean(exercise.name()).isBlank() ? "이름 미확인 운동" : clean(exercise.name())) + (exercise.durationMinutes() == null ? "" : " · " + exercise.durationMinutes() + "분")
                    + (exercise.caloriesBurned() == null ? "" : " · 기록 소모량 " + exercise.caloriesBurned() + " kcal") + "."));
            for (var group : context.meals()) {
                String nutrient = group.protein() != null ? "단백질 합계 " + number(group.protein()) + "g"
                        : group.calories() != null ? "섭취 합계 " + group.calories() + " kcal" : "영양 수치 일부 미공개";
                add(meal(group.mealType()) + " 기록은 " + group.recordedDays() + "일 · " + group.recordCount()
                        + "건, " + nutrient + ".");
            }
            var previous = context.previousPeriod();
            if (previous != null) {
                var before = previous.totals(); var now = data.totals();
                if (before.foodRecordedDays() > 0 && now.foodRecordedDays() > 0
                        && before.consumedCalories() != null && now.consumedCalories() != null) {
                    add("기록된 날의 섭취 평균: 이전 " + average(before.consumedCalories(), before.foodRecordedDays())
                            + " kcal(" + before.foodRecordedDays() + "일), 이번 "
                            + average(now.consumedCalories(), now.foodRecordedDays()) + " kcal(" + now.foodRecordedDays() + "일).");
                }
                if (before.exerciseRecordedDays() > 0 && now.exerciseRecordedDays() > 0
                        && before.exerciseMinutes() != null && now.exerciseMinutes() != null) {
                    add("운동 기록 시간: 이전 " + before.exerciseMinutes() + "분(" + before.exerciseRecordedDays()
                            + "일), 이번 " + now.exerciseMinutes() + "분(" + now.exerciseRecordedDays() + "일).");
                }
                notes.add("비교 기간: " + previous.startDate() + "~" + previous.endDate() + ". 바로 앞의 같은 일수이며, 기록 범위가 달라 실제 생활 변화로 단정하지 않아요.");
            }
            var weight = context.weight();
            if (weight != null && weight.currentWeight() != null && !"UNKNOWN".equals(weight.goalDirection())) {
                String direction = switch (weight.goalDirection()) { case "LOSS" -> "감량"; case "GAIN" -> "증량"; default -> "유지"; };
                add("저장한 체중 목표는 " + direction + " 방향이에요. 기준 체중 측정일은 " + weight.recordedDate() + "이에요.");
            }
            if (context.foodObservationsTruncated() || context.exerciseObservationsTruncated())
                notes.add("음식·운동 이름은 최근 기록의 일부만 참고했어요. 그래프 집계에는 해당 기간 전체 기록이 포함돼요.");
        }
        if (facts.isEmpty()) for (var day : data.days()) {
            if (day.foodRecordCount() > 0) add(day.date() + "에 식사 " + day.foodRecordCount() + "건을 기록했어요.");
            if (day.exerciseRecordCount() > 0) add(day.date() + "에 운동 " + day.exerciseRecordCount() + "건"
                    + (day.exerciseMinutes() == null ? "" : " · " + day.exerciseMinutes() + "분") + "을 기록했어요.");
        }
        if (data.totals().foodRecordCount() == 0 && data.totals().exerciseRecordCount() == 0) facts.clear();
        if (facts.isEmpty()) add("선택한 기간에 저장된 식사·운동 기록이 없어요.");
        if ((data.totals().foodRecordCount() > 0 || data.totals().exerciseRecordCount() > 0)
                && data.profile() != null && data.profile().dailyCalorieGoal() != null)
            add("현재 앱에 저장한 하루 섭취 목표: " + data.profile().dailyCalorieGoal() + " kcal.");
        notes.add(0, "기록된 음식·운동만 분석했어요. 미기록은 결식이나 운동을 하지 않았다는 뜻이 아니에요.");
        notes.add(1, "운동 소모량은 섭취량에서 차감하지 않아요. 하루 목표는 현재 앱 설정값이에요.");
    }

    public Input input() { return new Input(data, List.copyOf(facts), sparse()); }
    public List<String> ids() { return facts.stream().map(Fact::id).toList(); }
    public boolean sparse() {
        int needed = Math.min(3, data.totalDays());
        return data.totals().foodRecordedDays() < needed || data.totals().exerciseRecordedDays() < needed;
    }
    public RecordInsight insight(RecordAnalysisNarrative narrative) {
        List<String> selected = narrative.evidenceIds().stream().map(id -> facts.stream()
                .filter(fact -> fact.id().equals(id)).findFirst().orElseThrow().text()).toList();
        return new RecordInsight(narrative.headline(), narrative.meaning(), selected, narrative.nextStep(), data.totalDays(),
                data.totals().foodRecordedDays(), data.totals().exerciseRecordedDays(), notes.stream().distinct().limit(4).toList());
    }
    public RecordInsight fallback() {
        boolean food = data.totals().foodRecordCount() > 0, exercise = data.totals().exerciseRecordCount() > 0;
        String headline = food && exercise ? "기록한 식사와 운동을 함께 살펴봤어요."
                : food ? "기록한 식사를 중심으로 살펴봤어요." : exercise ? "기록한 운동을 중심으로 살펴봤어요." : "선택한 기간에는 분석할 기록이 없어요.";
        String meaning = !food && !exercise ? "앱에 기록이 없다는 뜻이며 실제 식사나 운동 여부는 알 수 없어요."
                : sparse() ? "기간 전체를 평가하기보다, 확인되는 기록부터 참고하면 좋겠어요."
                : "목표와 비교할 수 있는 기록을 골랐어요. 실제 생활 전체를 단정하지는 않았어요.";
        String next = food ? "다음 식사는 기록했던 음식 구성을 살펴보고 목표에 맞는 메뉴를 골라보세요."
                : exercise ? "다음 운동은 기록했던 운동 중 몸 상태에 맞는 것부터 이어가 보세요."
                : "기록이 생기면 이 기간의 식사와 운동을 함께 살펴볼 수 있어요.";
        return new RecordInsight(headline, meaning, facts.stream().limit(2).map(Fact::text).toList(), next,
                data.totalDays(), data.totals().foodRecordedDays(), data.totals().exerciseRecordedDays(), notes.stream().distinct().limit(4).toList());
    }
    public static String text(RecordInsight insight, RecordAnalysisToolResult data) {
        return data.startDate() + "~" + data.endDate() + "\n식사 " + insight.foodRecordedDays() + "/" + insight.totalDays()
                + "일 · 운동 " + insight.exerciseRecordedDays() + "/" + insight.totalDays() + "일\n\n"
                + insight.headline() + "\n" + insight.meaning() + "\n\n내 기록의 근거\n• "
                + String.join("\n• ", insight.evidence()) + "\n\n다음 행동\n" + insight.nextStep();
    }
    private void add(String text) {
        String value = clean(text);
        if (facts.size() < 24 && !value.isBlank() && facts.stream().noneMatch(fact -> fact.text().equals(value)))
            facts.add(new Fact("F" + (facts.size() + 1), value.length() > 180 ? value.substring(0, 179) + "…" : value));
    }
    private static String clean(String value) {
        return value == null ? "" : value.replaceAll("https?://\\S+", "").replaceAll("[\\p{Cntrl}<>\\[\\]`*#]", " ").replaceAll("\\s+", " ").trim();
    }
    private static String meal(String value) {
        return switch (value == null ? "" : value) { case "BREAKFAST" -> "아침"; case "LUNCH" -> "점심"; case "DINNER" -> "저녁"; case "SNACK" -> "간식"; default -> "식사"; };
    }
    private static String number(BigDecimal value) { return value.stripTrailingZeros().toPlainString(); }
    private static String average(long value, int count) { return number(BigDecimal.valueOf(value).divide(BigDecimal.valueOf(count), 1, RoundingMode.HALF_UP)); }
}
