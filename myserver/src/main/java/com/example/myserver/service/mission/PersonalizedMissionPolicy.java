package com.example.myserver.service.mission;

import com.example.myserver.domain.member.ActivityLevel;
import com.example.myserver.domain.mission.MissionActionCategory;
import com.example.myserver.domain.mission.MissionKind;
import com.example.myserver.dto.ai.AiHealthContext;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;

/** Product-sized optional actions, not exercise prescriptions or nutrient deficiency diagnoses. */
@Component
public class PersonalizedMissionPolicy {
    public MissionActionPlanningContext create(AiHealthContext health, LocalDate today,
            List<String> recentCodes) {
        var latest = health == null ? null : health.dailyTrend().stream().filter(d -> !d.date().isAfter(today)
                && d.weightRecorded() && d.weight() != null && d.weight().signum() > 0)
                .max(Comparator.comparing(AiHealthContext.DailyHealthSnapshot::date))
                .map(d -> new MissionActionPlanningContext.WeightFact(d.weight(), d.date())).orElse(null);
        return create(health, today, recentCodes, latest);
    }

    public MissionActionPlanningContext create(AiHealthContext health, LocalDate today,
            List<String> recentCodes, MissionActionPlanningContext.WeightFact latest) {
        if (health == null || !today.equals(health.currentPeriod().period().endDate())) {
            throw new IllegalStateException("Mission health snapshot date mismatch");
        }
        if (latest != null && (latest.date() == null || latest.date().isAfter(today)
                || latest.weight() == null || latest.weight().signum() <= 0)) {
            throw new IllegalArgumentException("Mission dated weight fact");
        }
        List<MissionActionCandidate> basic = basics();
        List<MissionActionCandidate> personal = new ArrayList<>();
        activity(health, personal);
        nutrition(health, personal, latest);
        // A recent repeat is lower priority, not permanently forbidden: useful habits may recur.
        personal.sort(Comparator.comparing(action -> recentCodes.contains(action.actionCode())));
        int count = personal.size() >= 3 && health.currentPeriod().recordSummary().foodRecordedDays() >= 2
                && health.currentPeriod().exercise().exerciseDays() >= 2 ? 3 : Math.min(2, personal.size());
        if (count == 0) basic.add(gentleBasic());
        return new MissionActionPlanningContext(today, health, basic, personal, recentCodes, count, latest);
    }

    public List<MissionActionCandidate> defaults(MissionActionPlanningContext context) {
        List<MissionActionCandidate> selected = new ArrayList<>();
        // Cover food and movement/recovery before allowing an additional dietary action.
        context.eligibleActions().stream().filter(PersonalizedMissionPolicy::movement).findFirst().ifPresent(selected::add);
        context.eligibleActions().stream().filter(a -> a.category() == MissionActionCategory.NUTRITION)
                .findFirst().ifPresent(selected::add);
        for (var action : context.eligibleActions()) {
            if (selected.size() >= context.personalCount()) break;
            if (!selected.contains(action)) selected.add(action);
        }
        if (selected.size() > context.personalCount()) selected = new ArrayList<>(selected.subList(0, context.personalCount()));
        return resolve(context, selected.stream().map(MissionActionCandidate::actionCode).toList());
    }

    public List<MissionActionCandidate> resolve(MissionActionPlanningContext context, List<String> codes) {
        if (codes == null || codes.size() != context.personalCount()) throw new IllegalArgumentException("Mission selection count");
        Set<String> unique = new HashSet<>();
        List<MissionActionCandidate> selected = new ArrayList<>();
        for (String code : codes) {
            if (!unique.add(code)) throw new IllegalArgumentException("Repeated mission action");
            selected.add(context.eligibleActions().stream().filter(a -> a.actionCode().equals(code)).findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("Unsupported mission action")));
        }
        if (context.personalCount() >= 2
                && context.eligibleActions().stream().anyMatch(PersonalizedMissionPolicy::movement)
                && context.eligibleActions().stream().anyMatch(a -> a.category() == MissionActionCategory.NUTRITION)
                && (!selected.stream().anyMatch(PersonalizedMissionPolicy::movement)
                    || selected.stream().noneMatch(a -> a.category() == MissionActionCategory.NUTRITION))) {
            throw new IllegalArgumentException("Mission category coverage");
        }
        List<MissionActionCandidate> result = new ArrayList<>(context.basicActions());
        result.addAll(selected);
        if (result.size() < 3 || result.size() > 5) throw new IllegalArgumentException("Daily mission count");
        return List.copyOf(result);
    }

    public List<MissionActionCandidate> basicOnly() {
        List<MissionActionCandidate> result = basics(); result.add(gentleBasic()); return List.copyOf(result);
    }

    private static List<MissionActionCandidate> basics() {
        var result = new ArrayList<MissionActionCandidate>();
        result.add(action(MissionKind.BASIC, MissionActionCategory.HYDRATION, "WATER_GLASS", 1, "잔",
                "물 한 잔 마시기", "편한 시간에 물 한 잔을 천천히 마셔보세요. 수분 제한 안내를 받았다면 그 안내를 따라주세요.",
                "누구나 가볍게 시작할 수 있는 기본 실천입니다."));
        result.add(action(MissionKind.BASIC, MissionActionCategory.RECOVERY, "SCREEN_BREAK_BEFORE_BED", 30, "분",
                "잠들기 30분 전 휴대폰 내려놓기", "잠자리에 들기 전에는 휴대폰 대신 조용히 쉬는 시간을 가져보세요.",
                "취침 전 휴식 시간을 만드는 기본 실천입니다."));
        return result;
    }

    private static MissionActionCandidate gentleBasic() {
        return action(MissionKind.BASIC, MissionActionCategory.RECOVERY, "GENTLE_MOBILITY", 3, "분",
                "목과 어깨 가볍게 3분 풀기", "편한 자세에서 목과 어깨를 천천히 움직여보세요. 불편하거나 아프면 멈춰주세요.",
                "맞춤 실천에 필요한 정보가 부족해 가벼운 기본 실천을 준비했습니다.");
    }

    private static void activity(AiHealthContext h, List<MissionActionCandidate> out) {
        var profile = h.profile();
        var summary = h.currentPeriod().exercise();
        var today = h.dailyTrend().stream().filter(d -> d.date().equals(h.currentPeriod().period().endDate())).findFirst().orElse(null);
        if (today != null && today.exerciseRecorded() && today.exerciseMinutes() != null && today.exerciseMinutes() >= 30) {
            out.add(personal(MissionActionCategory.RECOVERY, "POST_ACTIVITY_STRETCH", 5, "분",
                    "운동 후 가볍게 5분 스트레칭", "오늘 운동을 마쳤다면 편한 범위에서 종아리와 어깨를 천천히 풀어보세요. 아프면 멈춰주세요.",
                    "오늘 저장한 운동 시간은 " + today.exerciseMinutes() + "분입니다. 추가 운동량보다 가벼운 마무리를 선택했습니다."));
            return;
        }
        boolean profileKnown = profile != null && profile.profileCompleted() && profile.activityLevel() != null;
        if (!profileKnown && summary.exerciseDays() == 0) return;
        Integer age = profile == null ? null : profile.age();
        int minutes = 10;
        if (summary.exerciseDays() >= 2 && summary.averageMinutesPerExerciseDay() != null) {
            minutes = Math.min(20, Math.max(5, summary.averageMinutesPerExerciseDay().intValue() / 2 / 5 * 5));
        } else if (profileKnown && (profile.activityLevel() == ActivityLevel.ACTIVE || profile.activityLevel() == ActivityLevel.VERY_ACTIVE)) {
            minutes = 15;
        }
        if (age != null && (age < 18 || age >= 65)) minutes = Math.min(minutes, 10);
        var running = h.exercisePattern().exerciseTypes().stream()
                .filter(e -> isRunning(e.exerciseName()) && e.count() >= 2 && e.totalMinutes() >= 30).findFirst().orElse(null);
        boolean experiencedRunner = running != null && summary.exerciseDays() >= 2 && age != null && age >= 18 && age < 65 && profileKnown
                && profile.activityLevel() != ActivityLevel.SEDENTARY;
        String reason = summary.exerciseDays() > 0
                ? "최근 7일 저장한 운동은 " + summary.exerciseDays() + "일, 총 " + summary.totalMinutes() + "분입니다. 익숙한 활동량 안에서 짧게 시작하도록 정했습니다."
                : "설정한 활동량은 ‘" + activityLabel(profile.activityLevel()) + "’입니다. 아직 운동 기록이 없어 걷기부터 제안합니다.";
        if (age != null && age >= 65) reason += " 나이를 고려해 짧은 걷기를 선택했습니다.";
        if (experiencedRunner) {
            minutes = Math.min(15, Math.max(5, (int)(running.totalMinutes() / running.count() / 2 / 5 * 5)));
            out.add(personal(MissionActionCategory.ACTIVITY, "EASY_RUN", minutes, "분",
                    "편한 속도로 " + minutes + "분 러닝", "최근 해본 러닝을 대화가 가능한 편한 속도로 해보세요. 몸 상태가 좋지 않거나 불편하면 걷기로 바꾸거나 쉬어도 됩니다.", reason));
        } else {
            out.add(personal(MissionActionCategory.ACTIVITY, "COMFORTABLE_WALK", minutes, "분",
                    "편한 속도로 " + minutes + "분 걷기", "오늘 편한 시간에 짧게 걸어보세요. 몸 상태에 맞게 시간을 줄이거나 쉬어도 됩니다.", reason));
        }
    }

    private static void nutrition(AiHealthContext h, List<MissionActionCandidate> out, MissionActionPlanningContext.WeightFact latest) {
        var p = h.profile();
        var n = h.currentPeriod().nutrition();
        int days = h.currentPeriod().recordSummary().foodRecordedDays();
        boolean goalKnown = p != null && p.profileCompleted() && p.dailyCalorieGoal() != null && p.dailyCalorieGoal() > 0;
        if (!goalKnown && days == 0) return;
        // Use exactly the app's existing 20%-of-energy planning target; not a clinical required intake.
        BigDecimal proteinTarget = goalKnown ? BigDecimal.valueOf(p.dailyCalorieGoal()).multiply(new BigDecimal("0.05")) : null;
        if (days >= 2 && proteinTarget != null && n.averageProteinPerRecordedDay() != null
                && n.averageProteinPerRecordedDay().compareTo(proteinTarget.multiply(new BigDecimal("0.8"))) < 0) {
            out.add(personal(MissionActionCategory.NUTRITION, "PROTEIN_WITH_MEAL", 1, "끼",
                    "한 끼에 두부·콩·달걀 중 하나 곁들이기", "오늘 한 끼에는 먹을 수 있는 단백질 식품을 골라 곁들여보세요. 알레르기나 따르는 식사 안내가 있다면 그에 맞게 선택하세요.",
                    "최근 " + days + "일의 식사 기록에서 단백질 평균은 " + number(n.averageProteinPerRecordedDay()) + "g, 앱의 계획 목표는 " + number(proteinTarget) + "g입니다. 미기록 식사는 포함하지 않았습니다."));
        }
        if (days >= 2 && n.averageCarbohydratePerRecordedDay() != null && n.averageFatPerRecordedDay() != null
                && n.averageProteinPerRecordedDay() != null) {
            BigDecimal carbohydrateEnergy = n.averageCarbohydratePerRecordedDay().multiply(BigDecimal.valueOf(4));
            BigDecimal fatEnergy = n.averageFatPerRecordedDay().multiply(BigDecimal.valueOf(9));
            BigDecimal allEnergy = carbohydrateEnergy.add(fatEnergy).add(n.averageProteinPerRecordedDay().multiply(BigDecimal.valueOf(4)));
            if (allEnergy.signum() > 0 && fatEnergy.compareTo(allEnergy.multiply(new BigDecimal("0.35"))) > 0) {
                out.add(personal(MissionActionCategory.NUTRITION, "STEAMED_OR_GRILLED_MEAL", 1, "끼",
                        "한 끼는 튀김 대신 찜·구이 선택하기", "오늘 한 끼에는 찜이나 구이 조리 메뉴를 선택하고 채소를 곁들여보세요. 식사를 거르거나 운동으로 보상할 필요는 없습니다.",
                        "최근 " + days + "일의 식사 기록에서는 지방의 열량 비중이 앱의 30% 계획 비율보다 높았습니다. 실제 조리법은 알 수 없어 한 끼 조리 선택을 제안합니다."));
            }
        }
        if (h.mealPattern().snackRecordedDays() >= 3) {
            out.add(personal(MissionActionCategory.NUTRITION, "FRUIT_SNACK", 1, "번",
                    "간식을 먹는다면 과일 한 가지 선택하기", "간식이 필요할 때 먹을 수 있는 과일 한 가지를 골라보세요. 간식을 먹지 않았다면 이 항목은 완료하지 않아도 됩니다.",
                    "최근 7일 중 간식 기록이 있는 날은 " + h.mealPattern().snackRecordedDays() + "일입니다. 간식의 종류나 실제 식사 전체를 단정하지 않았습니다."));
        }
        String goalReason = goalReason(p, latest);
        if (goalReason != null) {
            out.add(personal(MissionActionCategory.NUTRITION, "BALANCED_MEAL", 1, "끼",
                    "한 끼에 곡류·단백질·채소 함께 담기", "밥이나 곡류에 먹을 수 있는 단백질 식품과 채소를 함께 담아 한 끼를 구성해보세요. 식사를 거르지 않고 구성을 바꾸는 실천입니다.", goalReason));
        } else if (days > 0) {
            out.add(personal(MissionActionCategory.NUTRITION, "VEGETABLE_SIDE", 1, "가지",
                    "한 끼에 채소 반찬 한 가지 곁들이기", "오늘 한 끼에 먹을 수 있는 채소 반찬을 한 가지 더해보세요. 먹기 어려운 식품은 다른 채소로 바꿔도 됩니다.",
                    "최근 7일 중 식사 기록이 있는 날은 " + days + "일입니다. 기록만으로 채소 섭취를 단정하지 않고 한 끼 구성 실천을 제안합니다."));
        }
    }

    private static String goalReason(AiHealthContext.ProfileContext p, MissionActionPlanningContext.WeightFact latest) {
        if (p == null || !p.profileCompleted() || p.dailyCalorieGoal() == null) return null;
        String reason = "설정한 하루 계획 열량은 " + p.dailyCalorieGoal() + "kcal입니다.";
        if (latest != null && p.goalWeight() != null) {
            int comparison = p.goalWeight().compareTo(latest.weight());
            reason += " " + latest.date() + " 체중 " + number(latest.weight()) + "kg, 목표 " + number(p.goalWeight())
                    + "kg을 참고해 " + (comparison > 0 ? "빠뜨리지 않는 한 끼 구성을" : comparison < 0 ? "식사 제한 대신 균형 있는 한 끼를" : "유지하기 좋은 한 끼 구성을") + " 선택했습니다.";
        } else reason += " 현재 식사 전체를 알 수 없어 한 끼 구성을 중심으로 제안합니다.";
        return reason;
    }

    private static boolean movement(MissionActionCandidate a) { return a.category() == MissionActionCategory.ACTIVITY || a.category() == MissionActionCategory.RECOVERY; }
    private static boolean isRunning(String name) {
        // A treadmill name or mixed/free-text label is not evidence of running experience.
        return name != null && name.strip().matches("(?i)(러닝|런닝|달리기|조깅|running|jogging)");
    }
    private static String number(BigDecimal value) { return value.setScale(1, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString(); }
    private static String activityLabel(ActivityLevel level) { return switch(level) { case SEDENTARY -> "거의 활동하지 않음"; case LIGHT -> "가벼움"; case MODERATE -> "보통"; case ACTIVE -> "활발함"; case VERY_ACTIVE -> "매우 활발함"; }; }
    private static MissionActionCandidate personal(MissionActionCategory category, String code, int target, String unit, String title, String description, String reason) { return action(MissionKind.PERSONAL, category, code, target, unit, title, description, reason); }
    private static MissionActionCandidate action(MissionKind kind, MissionActionCategory category, String code, int target, String unit, String title, String description, String reason) { return new MissionActionCandidate(kind, category, code, BigDecimal.valueOf(target), unit, title, description, reason); }
}
