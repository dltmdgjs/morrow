package com.example.myserver.service.mission;

import com.example.myserver.domain.mission.MissionCategory;
import com.example.myserver.dto.ai.AiHealthContext;
import com.example.myserver.repository.DailyMissionRepository;
import com.example.myserver.service.AiHealthContextService;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Service;

/** Reuses the bounded health aggregation and sends only coarse record facts to the model. */
@Service
public class MissionPlanningContextService {
    private final AiHealthContextService healthContexts;
    private final DailyMissionRepository missions;

    public MissionPlanningContextService(AiHealthContextService healthContexts,
            DailyMissionRepository missions) {
        this.healthContexts = healthContexts;
        this.missions = missions;
    }

    public MissionPlanningContext create(Long memberId, LocalDate today) {
        AiHealthContext health = healthContexts.create(memberId);
        if (!today.equals(health.currentPeriod().period().endDate())) {
            throw new IllegalStateException("Mission context date changed during generation");
        }
        var current = health.currentPeriod();
        var previous = health.previousPeriod();
        int foodDays = current.recordSummary().foodRecordedDays();
        int exerciseDays = current.exercise().exerciseDays();
        int weightDays = current.recordSummary().weightRecordedDays();

        List<MissionContextFact> facts = new ArrayList<>();
        facts.add(fact(facts, "최근 7일 앱에 저장된 식사 기록이 있는 날은 " + foodDays + "일입니다.",
                foodDays == 0 ? "최근 앱에서 식사 기록을 아직 확인하기 어려웠어요."
                        : foodDays == 1 ? "최근 앱에 저장된 식사 기록이 있는 날이 있어요."
                        : "최근 앱에 저장된 식사 기록이 여러 날에 걸쳐 있어요.", MissionCategory.NUTRITION));
        facts.add(fact(facts, "최근 7일 앱에 저장된 운동 기록이 있는 날은 " + exerciseDays +
                "일이고 운동 기록은 " + current.exercise().totalExerciseCount() + "건입니다.",
                exerciseDays == 0 ? "최근 앱에서 운동 기록을 아직 확인하기 어려웠어요."
                        : "최근 앱에 저장된 운동 기록을 바탕으로 활동 미션을 제안했어요.", MissionCategory.ACTIVITY));
        if (foodDays >= exerciseDays + 2) {
            facts.add(fact(facts, "최근 7일 앱의 식사 기록일 " + foodDays + "일은 운동 기록일 "
                    + exerciseDays + "일보다 많습니다.",
                    "최근 앱에 저장된 기록에서는 식사 기록이 있는 날에 비해 운동 기록이 있는 날이 적었어요.",
                    MissionCategory.ACTIVITY));
        } else if (exerciseDays >= foodDays + 2) {
            facts.add(fact(facts, "최근 7일 앱의 운동 기록일 " + exerciseDays + "일은 식사 기록일 "
                    + foodDays + "일보다 많습니다.",
                    "최근 앱에 저장된 기록에서는 운동 기록이 있는 날에 비해 식사 기록이 있는 날이 적었어요.",
                    MissionCategory.NUTRITION));
        }
        if (previous.exercise().exerciseDays() > exerciseDays && previous.exercise().exerciseDays() > 0) {
            facts.add(fact(facts, "앱에 저장된 운동 기록일은 최근 7일 " + exerciseDays
                    + "일, 직전 7일 " + previous.exercise().exerciseDays() + "일입니다.",
                    "최근 앱에 저장된 운동 기록은 직전 기간보다 적었어요.", MissionCategory.ACTIVITY));
        }
        var meals = health.mealPattern();
        int maxMealDays = Math.max(meals.breakfastRecordedDays(),
                Math.max(meals.lunchRecordedDays(), meals.dinnerRecordedDays()));
        int minMealDays = Math.min(meals.breakfastRecordedDays(),
                Math.min(meals.lunchRecordedDays(), meals.dinnerRecordedDays()));
        if (maxMealDays >= 2 && maxMealDays - minMealDays >= 2) {
            facts.add(fact(facts, "최근 7일 앱의 아침·점심·저녁 식사 기록일은 각각 "
                    + meals.breakfastRecordedDays() + "일, " + meals.lunchRecordedDays() + "일, "
                    + meals.dinnerRecordedDays() + "일입니다.",
                    "최근 앱에 저장된 식사 기록은 일부 시간대에 더 많이 모여 있었어요.",
                    MissionCategory.NUTRITION));
        }
        if (weightDays > 0) {
            facts.add(fact(facts, "최근 7일 앱에 저장된 체중 기록이 있는 날은 " + weightDays + "일입니다.",
                    "최근 앱에 저장된 체중 기록을 바탕으로 기록 미션을 제안했어요.",
                    MissionCategory.RECORD));
        }
        var todaySnapshot = health.dailyTrend().stream().filter(day -> day.date().equals(today))
                .findFirst().orElse(null);
        if (todaySnapshot != null) {
            facts.add(fact(facts, "오늘 앱에 저장된 기록 종류: 식사 " + yesNo(todaySnapshot.foodRecorded())
                    + ", 운동 " + yesNo(todaySnapshot.exerciseRecorded()) + ", 체중 "
                    + yesNo(todaySnapshot.weightRecorded()) + ".",
                    "오늘 앱에 저장된 기록을 참고해 미션을 준비했어요.", MissionCategory.RECORD));
        }

        var history = missions.findTop7ByMemberIdAndMissionDateBeforeOrderByMissionDateDesc(memberId, today)
                .stream().filter(mission -> !mission.pending())
                .map(mission -> new MissionPlanningContext.RecentMission(mission.getCategory(),
                        mission.getTitle(), mission.getDescription(), mission.getStatus()))
                .toList();
        boolean meaningful = foodDays >= 2 || exerciseDays >= 2 || foodDays + exerciseDays >= 2;
        MissionCategory preferredCategory = foodDays >= exerciseDays + 2
                ? MissionCategory.ACTIVITY
                : exerciseDays >= foodDays + 2 ? MissionCategory.NUTRITION : null;
        return new MissionPlanningContext(today, facts, history, meaningful, preferredCategory);
    }

    private static MissionContextFact fact(List<MissionContextFact> existing, String text,
            String reason, MissionCategory category) {
        return new MissionContextFact("F" + (existing.size() + 1), text, reason, category);
    }

    private static String yesNo(boolean present) { return present ? "있음" : "없음"; }
}
