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

    @Test void actualPeriodWeightAndGoalAreFirstAndCanShareTwoFactsWithFoodAndExercise() {
        var evidence = new RecordAnalysisEvidence(weightData(true, true, true));
        var facts = evidence.input().approvedEvidence();
        assertThat(facts.get(0).id()).isEqualTo("WEIGHT_CHANGE");
        assertThat(facts.get(0).text()).contains("10/19 72.4", "10/21 71.2 kg", "-1.2 kg", "2일 측정",
                "현재 목표 67 kg과 차이 5.4 → 4.2 kg");
        assertThat(facts.get(1).id()).isEqualTo("PERIOD_RECORDS");
        assertThat(facts.get(1).text()).contains("식사 3일 평균 1800 kcal", "단백질 평균 80g", "현재 하루 목표 1900 kcal",
                "운동 3일", "90분", "기록 소모 450 kcal");
        var narrative = new RecordAnalysisNarrative("체중이 줄고 현재 목표와의 차이가 좁아졌어요.",
                "식사 기록의 단백질과 운동 시간을 함께 살펴볼 수 있지만 체중 변화의 원인을 단정하지 않았어요.",
                List.of("WEIGHT_CHANGE", "PERIOD_RECORDS"), "다음 점심에는 기록했던 두부 메뉴를 선택해보세요.");
        var insight = evidence.insight(narrative);
        assertThat(insight.evidence()).containsExactly(facts.get(0).text(), facts.get(1).text());
        assertThat(facts).allSatisfy(fact -> assertThat(fact.text()).hasSizeLessThanOrEqualTo(180));
        assertThat(insight.detailNotes()).hasSizeLessThanOrEqualTo(4).allSatisfy(note -> assertThat(note).hasSizeLessThanOrEqualTo(180));
        assertThat(insight.detailNotes()).anySatisfy(note -> assertThat(note).contains("체중", "효과나 체지방 감소로 단정할 수 없어요"));
    }

    @Test void aWeightTrendCannotBeSilentlyOmittedFromSelectedEvidenceOrInterpretation() {
        var evidence = new RecordAnalysisEvidence(weightData(true, true, true));
        var valid = new RecordAnalysisNarrative("체중이 줄고 현재 목표와의 차이가 좁아졌어요.",
                "식사 기록의 단백질과 운동 시간을 함께 비교했어요.", List.of("WEIGHT_CHANGE", "PERIOD_RECORDS"),
                "다음 점심에는 기록했던 두부 메뉴를 선택해보세요.");
        assertThatCode(() -> evidence.insight(valid)).doesNotThrowAnyException();
        assertThatThrownBy(() -> evidence.insight(new RecordAnalysisNarrative(valid.headline(), valid.meaning(),
                List.of("PERIOD_RECORDS"), valid.nextStep()))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> evidence.insight(new RecordAnalysisNarrative(valid.headline(), valid.meaning(),
                List.of("WEIGHT_CHANGE"), valid.nextStep()))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> evidence.insight(new RecordAnalysisNarrative("식사와 운동을 비교했어요.", valid.meaning(),
                valid.evidenceIds(), valid.nextStep()))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void weightOnlyRecordsAreNotClearedOrReportedAsAnEmptyPeriod() {
        var evidence = new RecordAnalysisEvidence(weightData(false, false, true));
        assertThat(evidence.fallback().evidence()).anySatisfy(value -> assertThat(value).contains("72.4", "71.2", "67 kg"));
        assertThat(evidence.fallback().headline()).contains("체중이 줄었어요");
        assertThat(evidence.fallback().headline()).doesNotContain("기록이 없어요");
        assertThat(evidence.fallback().meaning()).contains("현재 목표 체중과의 차이가 줄었어요");
    }

    @Test void singleMeasurementAndStaleLatestWeightNeverBecomeAPeriodChange() {
        var source = weightData(true, false, false);
        var single = new RecordAnalysisEvidence(source);
        assertThat(single.fallback().headline()).contains("한 번만 측정");
        assertThat(single.input().approvedEvidence()).anySatisfy(fact -> assertThat(fact.text()).contains("71.2 kg", "변화량은 비교하지 않았어요"));
        assertThat(single.ids()).doesNotContain("WEIGHT_CHANGE");
        var staleWeight = new WeightContext(new BigDecimal("71.2"), START.minusDays(4), "LOSS");
        var old = source.context();
        var stale = new RecordAnalysisEvidence(new RecordAnalysisToolResult(source.startDate(), source.endDate(), source.totalDays(),
                source.profile(), source.days(), source.totals(), new AnalysisContext(old.foodObservations(), old.foodObservationCount(), false,
                old.exerciseObservations(), old.exerciseObservationCount(), false, old.meals(), old.previousPeriod(), staleWeight)));
        assertThat(stale.ids()).doesNotContain("WEIGHT_CHANGE");
        assertThat(stale.fallback().detailNotes()).anySatisfy(note -> assertThat(note).contains(START.minusDays(4).toString(), "분석 기간 밖"));
    }

    @Test void selectedPeriodFactsBecomeWeightFoodAndExerciseCardsWithoutChangingTheOriginalEvidence() {
        var evidence = new RecordAnalysisEvidence(weightData(true, true, true));
        var insight = evidence.fallback();
        var original = List.copyOf(insight.evidence());
        var cards = evidence.cards(insight);
        assertThat(cards).extracting(card -> card.category()).containsExactly("WEIGHT", "FOOD", "EXERCISE");
        assertThat(cards.get(0).value()).isEqualTo("72.4 → 71.2 kg");
        assertThat(cards.get(0).details()).containsExactly("10/19 → 10/21 · 2일 측정", "측정값 차이 -1.2 kg",
                "현재 목표 67 kg · 목표와 차이 5.4 → 4.2 kg");
        assertThat(cards.get(1).value()).isEqualTo("1800 kcal");
        assertThat(cards.get(1).details()).containsExactly("식사 3일 기록 · 기록한 날 기준 평균", "단백질 평균 80 g", "현재 하루 섭취 목표 1900 kcal");
        assertThat(cards.get(2).value()).isEqualTo("90분");
        assertThat(cards.get(2).details()).containsExactly("운동 3일 기록", "기록 소모량 450 kcal");
        assertThat(insight.evidence()).containsExactlyElementsOf(original);
        assertThat(evidence.input().approvedEvidence().subList(0, 2)).extracting(fact -> fact.text())
                .containsExactlyElementsOf(original);
        assertThatThrownBy(() -> cards.add(cards.get(0))).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> cards.get(0).details().add("변경")).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test void cardsDoNotCreateZeroValuesOrUnselectedFactsWhenMeasurementsAreUnknownOrMissing() {
        var source = weightData(true, true, true);
        var unknown = new Totals(3, 3, null, null, null, null, null, null, 3, 3);
        var evidence = new RecordAnalysisEvidence(new RecordAnalysisToolResult(source.startDate(), source.endDate(), source.totalDays(),
                null, source.days(), unknown, source.context()));
        var cards = evidence.cards(evidence.fallback());
        assertThat(cards).extracting(card -> card.value()).containsExactly("72.4 → 71.2 kg", "섭취 열량 미확인", "운동 시간 미확인");
        assertThat(cards.get(1).details()).containsExactly("식사 3일 기록 · 기록한 날 기준 평균");
        assertThat(cards.get(2).details()).containsExactly("운동 3일 기록");
        var weightOnly = new RecordAnalysisEvidence(weightData(false, false, true));
        assertThat(weightOnly.cards(weightOnly.fallback())).extracting(card -> card.category()).containsExactly("WEIGHT", "RECORD");
        assertThat(evidence.cards(null)).isEmpty();
    }

    @Test void sparseAndEmptyEvidenceKeepTheExactSelectedTextWithoutInferringAWeightTrend() {
        for (var source : List.of(data(7, totals(2, 1, 1500L, 65L), null), data(7, totals(0, 0, null, null), context(null)),
                weightData(true, false, false))) {
            var evidence = new RecordAnalysisEvidence(source);
            var insight = evidence.fallback();
            var cards = evidence.cards(insight);
            assertThat(cards).allSatisfy(card -> {
                if (card.category().equals("RECORD")) {
                    assertThat(insight.evidence()).contains(card.value()); assertThat(card.details()).isEmpty();
                }
            });
            assertThat(cards).noneSatisfy(card -> assertThat(card.category()).isEqualTo("WEIGHT"));
        }
    }

    @Test void cardAveragesUseRecordedDaysWithTheExistingOneDecimalRoundingAndCurrentGoalCanBeAbsent() {
        var source = weightData(true, true, true);
        var trend = source.context().weight().trend();
        var weight = new WeightContext(trend.lastWeight(), trend.lastDate(), "UNKNOWN", source.context().weight().observations(),
                new WeightTrend(trend.firstDate(), trend.firstWeight(), trend.lastDate(), trend.lastWeight(), trend.recordedDays(),
                        trend.change(), null, "UNKNOWN"));
        var context = new AnalysisContext(List.of(), 0, false, List.of(), 0, false, List.of(), null, weight);
        var total = new Totals(2, 1, 1501L, null, BigDecimal.ONE, null, 65L, 100L, 2, 1);
        var evidence = new RecordAnalysisEvidence(new RecordAnalysisToolResult(source.startDate(), source.endDate(), source.totalDays(),
                null, source.days(), total, context));
        var cards = evidence.cards(evidence.fallback());
        assertThat(cards.get(0).details()).contains("현재 목표 체중 미설정");
        assertThat(cards.get(1).value()).isEqualTo("750.5 kcal");
        assertThat(cards.get(1).details()).containsExactly("식사 2일 기록 · 기록한 날 기준 평균", "단백질 평균 0.5 g");
        assertThat(cards.get(2).value()).isEqualTo("65분");
    }

    private static RecordAnalysisToolResult weightData(boolean food, boolean exercise, boolean trendKnown) {
        BigDecimal first = new BigDecimal("72.4"), last = new BigDecimal("71.2"), goal = new BigDecimal("67");
        var observations = trendKnown ? List.of(new WeightObservation(START, first), new WeightObservation(START.plusDays(2), last))
                : List.of(new WeightObservation(START.plusDays(2), last));
        var weight = new WeightContext(last, START.plusDays(2), "LOSS", observations,
                trendKnown ? new WeightTrend(START, first, START.plusDays(2), last, 2, new BigDecimal("-1.2"), goal, "TOWARD") : null);
        var totals = new Totals(food ? 3 : 0, exercise ? 3 : 0, food ? 5400L : null,
                food ? new BigDecimal("630") : null, food ? new BigDecimal("240") : null, food ? new BigDecimal("180") : null,
                exercise ? 90L : null, exercise ? 450L : null, food ? 3 : 0, exercise ? 3 : 0);
        var profile = new AiHealthContext.ProfileContext(true, null, null, null, last, goal, 1900, null);
        var context = new AnalysisContext(food ? List.of(new FoodObservation(START, "LUNCH", "두부 메뉴")) : List.of(),
                food ? 3 : 0, false, exercise ? List.of(new ExerciseObservation(START, "빠르게 걷기", "CARDIO", 30, 150)) : List.of(),
                exercise ? 3 : 0, false, List.of(), null, weight);
        return new RecordAnalysisToolResult(START, START.plusDays(2), 3, profile,
                IntStream.range(0, 3).mapToObj(n -> day(START.plusDays(n), food ? 1 : 0, exercise ? 1 : 0)).toList(), totals, context);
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
