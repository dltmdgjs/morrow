package com.example.myserver.service.chatguard;

import static org.assertj.core.api.Assertions.*;

import com.example.myserver.dto.ai.AiHealthContext;
import com.example.myserver.dto.chat.tool.RecordAnalysisToolResult;
import com.example.myserver.dto.chat.tool.RecordAnalysisToolResult.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** All facts are synthetic; the model may select approved IDs but cannot author the UI evidence. */
class RecordAnalysisEvidenceTest {
    private static final LocalDate START = LocalDate.of(2026, 10, 19);

    @Test void contextualFoodNamesMealTypesAndExerciseDetailsBecomeBoundedServerFacts() {
        var source = data(7, totals(2, 1, 1500L, 65L), new AnalysisContext(
                List.of(new FoodObservation(START, "LUNCH", "달걀"), new FoodObservation(START, "LUNCH", "국밥"),
                        new FoodObservation(START, "LUNCH", "달걀")), 3, false,
                List.of(new ExerciseObservation(START, "실내 자전거", "CARDIO", 65, 443)), 1, false,
                List.of(new MealSummary("LUNCH", 2, 3, 1500L, BigDecimal.ONE, new BigDecimal("45"), BigDecimal.ONE)),
                null, new WeightContext(new BigDecimal("64"), START, "LOSS")));
        var evidence = new RecordAnalysisEvidence(source); String all = evidence.input().approvedEvidence().toString();
        assertThat(all).contains("점심", "달걀, 국밥", "실내 자전거", "65분", "443 kcal", "단백질 합계 45g", "감량");
        assertThat(evidence.input().approvedEvidence()).allSatisfy(fact -> {
            assertThat(fact.id()).matches("F[1-9][0-9]*"); assertThat(fact.text().length()).isLessThanOrEqualTo(180);
        });
        assertThat(evidence.ids()).doesNotHaveDuplicates();
        assertThat(evidence.sparse()).isTrue();
    }

    @Test void serverFactsHaveAtMostTwentyFourUniqueIdsEvenWithThirtyOneFullDays() {
        var days = IntStream.range(0, 31).mapToObj(n -> day(START.plusDays(n), 1, 1)).toList();
        var evidence = new RecordAnalysisEvidence(new RecordAnalysisToolResult(START, START.plusDays(30), 31,
                null, days, totals(31, 31, 31000L, 930L)));
        assertThat(evidence.ids()).hasSize(24).doesNotHaveDuplicates();
        assertThat(evidence.input().approvedEvidence()).allSatisfy(fact -> assertThat(fact.text().length()).isLessThanOrEqualTo(180));
        assertThat(evidence.sparse()).isFalse();
    }

    @Test void averageComparisonUsesRecordedDayDenominatorsNotAllCalendarDays() {
        var before = totals(1, 1, 1000L, 30L);
        var source = data(7, totals(2, 1, 1500L, 65L), context(new Comparison(START.minusDays(7), START.minusDays(1), 7, before)));
        var evidence = new RecordAnalysisEvidence(source);
        String facts = evidence.input().approvedEvidence().toString();
        assertThat(facts).contains("이전 1000 kcal(1일), 이번 750 kcal(2일)");
        assertThat(facts).doesNotContain("214.3 kcal", "142.9 kcal");
        assertThat(facts).contains("운동 기록 시간: 이전 30분(1일), 이번 65분(1일)");
        assertThat(evidence.fallback().detailNotes()).anyMatch(note -> note.contains("실제 생활 변화로 단정하지 않아요"));
    }

    @Test void observedZeroCanBeComparedButUnknownValuesNeverBecomeZero() {
        var prior = new Comparison(START.minusDays(7), START.minusDays(1), 7, totals(1, 0, 0L, null));
        String observed = new RecordAnalysisEvidence(data(7, totals(2, 0, 1500L, null), context(prior)))
                .input().approvedEvidence().toString();
        assertThat(observed).contains("이전 0 kcal(1일), 이번 750 kcal(2일)");
        var unknown = new Comparison(START.minusDays(7), START.minusDays(1), 7, totals(1, 0, null, null));
        String missing = new RecordAnalysisEvidence(data(7, totals(2, 0, 1500L, null), context(unknown)))
                .input().approvedEvidence().toString();
        assertThat(missing).doesNotContain("섭취 평균", "이전 0 kcal");
    }

    @Test void narrativeSelectsOnlyServerEvidenceTextAndCannotSubstituteAClaimForAnId() {
        var evidence = new RecordAnalysisEvidence(data(1, totals(1, 1, 500L, 30L), context(null)));
        String id = evidence.ids().get(0);
        String json = "{\"headline\":\"기록한 선택부터 살펴볼게요.\",\"meaning\":\"확인된 내용을 다음 선택에 참고해 보세요.\","
                + "\"evidenceIds\":[\"" + id + "\"],\"nextStep\":\"다음 식사는 이전에 먹었던 음식 구성을 살펴보세요.\"}";
        var narrative = RecordAnalysisNarrative.parse(json, evidence.ids(), evidence.sparse());
        var insight = evidence.insight(narrative);
        String approved = evidence.input().approvedEvidence().stream().filter(fact -> fact.id().equals(id)).findFirst().orElseThrow().text();
        assertThat(insight.evidence()).containsExactly(approved);
        assertThat(insight.evidence()).doesNotContain(narrative.meaning());
        assertThatThrownBy(() -> RecordAnalysisNarrative.parse(json.replace(id, "MODEL_INVENTED"), evidence.ids(), false))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(RecordAnalysisEvidence.text(insight, evidence.input().record())).contains("내 기록의 근거", "다음 행동", approved);
    }

    @Test void sparseFallbackHasOneShortScopeNoticeAndBoundedDistinctDetails() {
        var base = context(new Comparison(START.minusDays(7), START.minusDays(1), 7, totals(0, 0, null, null)));
        var context = new AnalysisContext(base.foodObservations(), 80, true, base.exerciseObservations(), 40, true,
                base.meals(), base.previousPeriod(), base.weight());
        var evidence = new RecordAnalysisEvidence(data(7, totals(2, 1, 1500L, 65L), context));
        var fallback = evidence.fallback();
        assertThat(evidence.sparse()).isTrue();
        assertThat(fallback.evidence()).hasSizeBetween(1, 2).doesNotHaveDuplicates();
        assertThat(fallback.detailNotes()).hasSizeLessThanOrEqualTo(4).doesNotHaveDuplicates();
        assertThat(fallback.detailNotes()).anySatisfy(note -> assertThat(note).contains("최근 기록의 일부"));
        assertThat(fallback.headline() + fallback.meaning() + fallback.nextStep()).doesNotContain("부족", "과다", "습관", "굶", "기록하기");
    }

    @Test void anEmptyPeriodCannotTurnAStoredGoalIntoItsMainObservation() {
        var source = new RecordAnalysisToolResult(START, START.plusDays(6), 7, profile(),
                IntStream.range(0, 7).mapToObj(n -> day(START.plusDays(n), 0, 0)).toList(), totals(0, 0, null, null), context(null));
        var fallback = new RecordAnalysisEvidence(source).fallback();
        assertThat(fallback.headline()).contains("기록이 없어요");
        assertThat(fallback.evidence().get(0)).contains("저장된 식사·운동 기록이 없어요");
        assertThat(fallback.nextStep()).doesNotContain("미션", "기록하기", "기록해");
    }

    @Test void knownDaysStillProvideFallbackObservationsWhenTheProfileContainsAGoal() {
        var evidence = new RecordAnalysisEvidence(data(7, totals(2, 1, 1500L, 65L), null));
        assertThat(evidence.fallback().evidence()).anySatisfy(value -> assertThat(value).contains("기록했어요"));
    }

    private static RecordAnalysisToolResult data(int days, Totals totals, AnalysisContext context) {
        var values = IntStream.range(0, days).mapToObj(n -> day(START.plusDays(n),
                n < totals.foodRecordedDays() ? 1 : 0, n < totals.exerciseRecordedDays() ? 1 : 0)).toList();
        return new RecordAnalysisToolResult(START, START.plusDays(days - 1), days, profile(), values, totals, context);
    }
    private static AnalysisContext context(Comparison previous) {
        return new AnalysisContext(List.of(), 0, false, List.of(), 0, false, List.of(), previous, new WeightContext(null, null, "UNKNOWN"));
    }
    private static AiHealthContext.ProfileContext profile() {
        return new AiHealthContext.ProfileContext(true, null, null, null, null, new BigDecimal("60"), 1800, null);
    }
    private static Day day(LocalDate date, long food, long exercise) {
        return new Day(date, food, exercise, food > 0 ? 500L : null, food > 0 ? BigDecimal.ONE : null,
                food > 0 ? BigDecimal.ONE : null, food > 0 ? BigDecimal.ONE : null, exercise > 0 ? 30L : null, exercise > 0 ? 100L : null);
    }
    private static Totals totals(int foodDays, int exerciseDays, Long calories, Long minutes) {
        return new Totals(foodDays, exerciseDays, calories, null, null, null, minutes, null, foodDays, exerciseDays);
    }
}
