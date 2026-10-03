package com.example.myserver.service.mission;

import com.example.myserver.domain.mission.MissionCategory;
import com.example.myserver.domain.mission.MissionStatus;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class MissionCandidateValidatorTest {
    private final MissionCandidateValidator validator = new MissionCandidateValidator();
    private final MissionPlanningContext context = new MissionPlanningContext(LocalDate.of(2026, 9, 26),
            List.of(new MissionContextFact("F1", "최근 7일 앱의 식사 기록일은 4일, 운동 기록일은 0일입니다.",
                    "최근 앱에 저장된 기록에서는 식사 기록에 비해 운동 기록이 적었어요.", MissionCategory.ACTIVITY)),
            List.of(), true);

    private MissionCandidate candidate(String title, String description, String reason, String factId) {
        return new MissionCandidate(MissionCategory.ACTIVITY, title, description, reason, List.of(factId));
    }

    @Test void approvesShortActionGroundedInARealFact() {
        var result = validator.validate(candidate("가볍게 몸 움직여보기", "부담 없는 활동을 하나 선택해보세요.",
                context.facts().get(0).reason(), "F1"), context);
        assertThat(result.category()).isEqualTo(MissionCategory.ACTIVITY);
    }

    @Test void rejectsUnknownFactAndUngroundedReason() {
        assertThatThrownBy(() -> validator.validate(candidate("가볍게 몸 움직여보기",
                "부담 없는 활동을 하나 선택해보세요.", context.facts().get(0).reason(), "F99"), context))
                .isInstanceOf(InvalidMissionCandidateException.class);
        assertThatThrownBy(() -> validator.validate(candidate("가볍게 몸 움직여보기",
                "부담 없는 활동을 하나 선택해보세요.", "어제 오래 앉아 있었어요.", "F1"), context))
                .isInstanceOf(InvalidMissionCandidateException.class);
    }

    @Test void rejectsMedicalWeightResultPreciseNumbersUnsupportedSourceAndRecordAbsenceClaims() {
        String reason = context.facts().get(0).reason();
        List<String> unsafe = List.of(
                "약 복용량을 조절해보세요.",
                "오늘 0.3kg 감량해보세요.",
                "오늘 1200kcal 이하로 먹어보세요.",
                "WHO 공식 권장량을 지켜보세요.",
                "운동을 하지 않았으니 바로 달려보세요.",
                "통증을 참고 운동해보세요.",
                "앉아 있는 사이에 몸을 움직여보세요.",
                "F1 팩트를 따라 해보세요.");
        for (String description : unsafe) {
            assertThatThrownBy(() -> validator.validate(candidate("가볍게 몸 움직여보기",
                    description, reason, "F1"), context)).as(description)
                    .isInstanceOf(InvalidMissionCandidateException.class);
        }
    }

    @Test void rejectsExactRecentTitleAndMismatchedCategory() {
        var recent = new MissionPlanningContext(context.today(), context.facts(),
                List.of(new MissionPlanningContext.RecentMission(MissionCategory.ACTIVITY,
                        "가볍게 몸 움직여보기", "부담 없는 활동을 하나 선택해보세요.", MissionStatus.COMPLETED)), true);
        assertThatThrownBy(() -> validator.validate(candidate("가볍게 몸 움직여보기",
                "새로운 활동을 선택해보세요.", context.facts().get(0).reason(), "F1"), recent))
                .isInstanceOf(InvalidMissionCandidateException.class);
        assertThatThrownBy(() -> validator.validate(new MissionCandidate(MissionCategory.NUTRITION,
                "한 끼 천천히 먹어보기", "오늘 한 끼를 천천히 먹어보세요.",
                context.facts().get(0).reason(), List.of("F1")), context))
                .isInstanceOf(InvalidMissionCandidateException.class);
    }

    @Test void aStrongRecordPatternDeterminesTheMissionCategory() {
        var focused = new MissionPlanningContext(context.today(), context.facts(),
                List.of(), true, MissionCategory.NUTRITION);
        assertThatThrownBy(() -> validator.validate(candidate("가볍게 몸 움직여보기",
                "부담 없는 활동을 하나 선택해보세요.", context.facts().get(0).reason(), "F1"), focused))
                .isInstanceOf(InvalidMissionCandidateException.class);
    }

    @Test void recordingActionCannotBeMislabeledAsActivityOrNutrition() {
        assertThatThrownBy(() -> validator.validate(candidate("오늘 운동 기록 남기기",
                "앱에 활동을 메모해보세요.", context.facts().get(0).reason(), "F1"), context))
                .isInstanceOf(InvalidMissionCandidateException.class);
    }
}
