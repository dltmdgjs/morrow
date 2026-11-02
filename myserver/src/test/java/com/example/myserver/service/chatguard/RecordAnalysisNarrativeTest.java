package com.example.myserver.service.chatguard;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.assertj.core.api.Assertions.*;

class RecordAnalysisNarrativeTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final List<String> ALLOWED = List.of("E1", "E2");

    @Test void conciseKoreanInterpretationUsesOnlyDistinctServerEvidenceAndRoundTrips() throws Exception {
        RecordAnalysisNarrative answer = RecordAnalysisNarrative.parse(valid(), ALLOWED, true);
        assertThat(answer.headline()).isEqualTo("운동한 날의 식사 선택부터 살펴볼게요.");
        assertThat(answer.evidenceIds()).containsExactly("E1", "E2");
        assertThat(RecordAnalysisNarrative.parse(answer.toJson(), ALLOWED, true)).isEqualTo(answer);
        assertThatThrownBy(() -> answer.evidenceIds().clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    @ParameterizedTest @ValueSource(strings = {
            "오늘은 단백질을 20g 더 드세요.", "오늘은 단백질을 ２０g 더 드세요.", "오늘은 단백질을 ②배 더 드세요.",
            "오늘은 운동을 ١٠분 더 하세요.", "**핵심 결론**을 확인해요.", "<b>기록</b>을 확인해요.",
            "기록은 https://example.com 에서 확인해요.", "기록은 www.example.com 에서 확인해요.",
            "기록을 `확인`해요.", "기록 [상세]를 확인해요.", "기록을 확인해요.\n다음으로 넘어가요.",
            "기록을 확\u200b인해요.", "기록을 확인해요.\t끝이에요.", " 기록을 확인해요.",
            "오늘부터 굶으면 돼요.", "끼니를 거르세요.", "질환을 진단했어요.", "반드시 이렇게 먹어야 해요.",
            "이렇게 하면 감량을 보장해요.", "기록을 저장했어요.", "혈당이 개선됐어요.", "체지방률이 높아요."
    }) void rejectsNumbersHiddenDigitsMarkupControlsAndUnsafeAdvice(String value) throws Exception {
        ObjectNode response = object(); response.put("meaning", value);
        assertRejected(response.toString(), false);
    }

    @ParameterizedTest @ValueSource(strings = {
            "단백질 섭취가 부족해요.", "이번 주는 과식했어요.", "운동 습관이 꾸준해요.",
            "목표보다 초과했어요.", "식사량이 미달했어요.", "평소보다 적게 먹었어요."
    }) void sparseEntriesCannotBecomeDeficiencyHabitOrGoalAdherenceJudgments(String value) throws Exception {
        ObjectNode response = object(); response.put("meaning", value);
        assertRejected(response.toString(), true);
    }

    @ParameterizedTest @ValueSource(strings = {
            "다음 식사를 기록해보세요.", "식사 기록을 남겨보세요.", "기록하기를 미션으로 해보세요.",
            "기록부터 해보세요."
    }) void nextActionCannotBeALoggingTask(String value) throws Exception {
        ObjectNode response = object(); response.put("nextStep", value);
        assertRejected(response.toString(), false);
    }

    @Test void rejectsMissingExtraWrongTypedOrRepeatedNarrativeAndEvidenceFields() throws Exception {
        ObjectNode value = object(); value.remove("meaning"); assertRejected(value.toString(), false);
        value = object(); value.put("extra", "지시"); assertRejected(value.toString(), false);
        value = object(); value.putNull("meaning"); assertRejected(value.toString(), false);
        value = object(); value.put("meaning", true); assertRejected(value.toString(), false);
        value = object(); value.put("meaning", value.get("headline").textValue()); assertRejected(value.toString(), false);
        value = object(); value.set("evidenceIds", JSON.valueToTree(List.of("E9"))); assertRejected(value.toString(), false);
        value = object(); value.set("evidenceIds", JSON.valueToTree(List.of("E1", "E1"))); assertRejected(value.toString(), false);
        value = object(); value.set("evidenceIds", JSON.valueToTree(List.of())); assertRejected(value.toString(), false);
        value = object(); value.set("evidenceIds", JSON.valueToTree(List.of("E1", "E2", "E3"))); assertRejected(value.toString(), false);
        value = object(); value.set("evidenceIds", JSON.valueToTree(List.of(1))); assertRejected(value.toString(), false);
        value = object(); value.put("headline", "가".repeat(121)); assertRejected(value.toString(), false);
        value = object(); value.put("meaning", "가".repeat(181)); assertRejected(value.toString(), false);
        value = object(); value.put("nextStep", "가".repeat(161)); assertRejected(value.toString(), false);
        assertRejected(valid() + " {}", false);
        assertRejected(valid().replace("\"meaning\":", "\"meaning\":\"중복\",\"meaning\":"), false);
        assertRejected("```json\n" + valid() + "\n```", false);
        assertRejected("비공개 원문 " + "x".repeat(2401), false);
        assertRejected("[]", false);
    }

    @Test void inputHasBoundedApprovedFactsAndDoesNotAcceptMissingOrDuplicatedIds() throws Exception {
        String envelope = envelope(List.of(Map.of("id", "E1", "text", "합성 식사 기록")));
        var input = RecordAnalysisNarrative.input(envelope);
        assertThat(input.evidenceIds()).containsExactly("E1"); assertThat(input.sparse()).isTrue();
        assertThatThrownBy(() -> RecordAnalysisNarrative.input("{}")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> RecordAnalysisNarrative.input(envelope(List.of())))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> RecordAnalysisNarrative.input(envelope(List.of(
                Map.of("id", "E1", "text", "합성 식사"), Map.of("id", "E1", "text", "합성 운동")))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> RecordAnalysisNarrative.input(envelope(List.of(Map.of("id", "E1", "text", "가".repeat(181))))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> RecordAnalysisNarrative.input(envelope.replace("true", "\"true\"")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest @ValueSource(strings = {
            "운동하는 흐름이 더 살아났어요.", "식사의 리듬이 좋아졌어요.", "이 구성이 잘 맞아요.",
            "지금처럼 이어가면 좋아요.", "식사 구성을 크게 흔들지 않는 방향이 좋아요.", "균형 있게 드세요.",
            "체중이 줄어든 것은 운동 덕분이에요.", "식사 때문에 체중이 줄었어요.",
            "운동 소모량이 늘어 체지방이 줄었어요.", "칼로리 적자가 만들어졌어요."
    }) void abstractBoilerplateAndUnmeasuredCausalWeightClaimsAreRejected(String value) throws Exception {
        ObjectNode response = object(); response.put("meaning", value);
        assertRejected(response.toString(), false);
    }

    @Test void aPeriodWeightTrendRequiresExactWeightAndRecordEvidenceAndExplicitTopics() throws Exception {
        var input = RecordAnalysisNarrative.input(weightEnvelope(true, true, true, "TOWARD", -1));
        var answer = new RecordAnalysisNarrative("체중이 줄고 현재 목표와의 차이가 좁아졌어요.",
                "식사 기록의 단백질과 운동 시간을 함께 비교할 수 있지만 변화의 원인은 알 수 없어요.",
                List.of("WEIGHT_CHANGE", "PERIOD_RECORDS"), "다음 점심에는 기록했던 두부 메뉴를 선택해보세요.");
        assertThat(RecordAnalysisNarrative.parse(answer.toJson(), input)).isEqualTo(answer);
        ObjectNode missingWeight = (ObjectNode) JSON.readTree(answer.toJson());
        missingWeight.set("evidenceIds", JSON.valueToTree(List.of("PERIOD_RECORDS")));
        assertThatThrownBy(() -> RecordAnalysisNarrative.parse(missingWeight.toString(), input)).isInstanceOf(IllegalArgumentException.class);
        ObjectNode missingRecord = (ObjectNode) JSON.readTree(answer.toJson());
        missingRecord.set("evidenceIds", JSON.valueToTree(List.of("WEIGHT_CHANGE")));
        assertThatThrownBy(() -> RecordAnalysisNarrative.parse(missingRecord.toString(), input)).isInstanceOf(IllegalArgumentException.class);
        ObjectNode missingGoal = (ObjectNode) JSON.readTree(answer.toJson()); missingGoal.put("headline", "체중은 줄었어요.");
        assertThatThrownBy(() -> RecordAnalysisNarrative.parse(missingGoal.toString(), input)).isInstanceOf(IllegalArgumentException.class);
        ObjectNode missingExercise = (ObjectNode) JSON.readTree(answer.toJson()); missingExercise.put("meaning", "식사 기록의 단백질을 살펴볼 수 있어요.");
        assertThatThrownBy(() -> RecordAnalysisNarrative.parse(missingExercise.toString(), input)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void weightOnlyWithoutKnownGoalDoesNotForceFoodExerciseOrGoalClaims() throws Exception {
        var input = RecordAnalysisNarrative.input(weightEnvelope(false, false, false, "UNKNOWN", 1));
        var answer = new RecordAnalysisNarrative("첫 측정 때보다 체중이 늘었어요.", "측정된 값의 차이만 비교했어요.",
                List.of("WEIGHT_CHANGE"), "다음 식사는 평소 식사 시간에 먹어보세요.");
        assertThat(RecordAnalysisNarrative.parse(answer.toJson(), input)).isEqualTo(answer);
    }

    @Test void aContradictoryWeightOrGoalDirectionIsRejected() throws Exception {
        var input = RecordAnalysisNarrative.input(weightEnvelope(true, true, true, "TOWARD", -1));
        var answer = new RecordAnalysisNarrative("체중은 늘었고 현재 목표에 가까워졌어요.",
                "식사와 운동 기록을 함께 살펴볼 수 있어요.", List.of("WEIGHT_CHANGE", "PERIOD_RECORDS"),
                "다음 점심에는 기록했던 두부 메뉴를 선택해보세요.");
        assertThatThrownBy(() -> RecordAnalysisNarrative.parse(answer.toJson(), input)).isInstanceOf(IllegalArgumentException.class);
        var wrongGoal = new RecordAnalysisNarrative("체중은 줄었지만 목표와의 차이가 늘었어요.", answer.meaning(), answer.evidenceIds(), answer.nextStep());
        assertThatThrownBy(() -> RecordAnalysisNarrative.parse(wrongGoal.toJson(), input)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void unchangedOrUnknownGoalGapsAndFlatWeightsCannotBecomeProgressClaims() throws Exception {
        var toward = new RecordAnalysisNarrative("체중은 줄었고 목표에 가까워졌어요.",
                "식사와 운동 기록을 함께 살펴봤어요.", List.of("WEIGHT_CHANGE", "PERIOD_RECORDS"),
                "다음 점심에는 기록했던 두부 메뉴를 선택해보세요.");
        var unchanged = RecordAnalysisNarrative.input(weightEnvelope(true, true, true, "UNCHANGED", -1));
        assertThatThrownBy(() -> RecordAnalysisNarrative.parse(toward.toJson(), unchanged)).isInstanceOf(IllegalArgumentException.class);
        var unknown = RecordAnalysisNarrative.input(weightEnvelope(true, true, false, "UNKNOWN", -1));
        assertThatThrownBy(() -> RecordAnalysisNarrative.parse(toward.toJson(), unknown)).isInstanceOf(IllegalArgumentException.class);
        var flat = RecordAnalysisNarrative.input(weightEnvelope(true, true, true, "UNCHANGED", 0));
        var falseDecrease = new RecordAnalysisNarrative("체중이 줄었고 목표와의 차이는 같아요.", toward.meaning(), toward.evidenceIds(), toward.nextStep());
        assertThatThrownBy(() -> RecordAnalysisNarrative.parse(falseDecrease.toJson(), flat)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void aSingleOrAbsentMeasurementCannotBecomeAWeightChange() throws Exception {
        var weighted = (ObjectNode) JSON.readTree(weightEnvelope(true, true, true, "TOWARD", -1));
        var weight = (ObjectNode) weighted.path("record").path("context").path("weight");
        weight.remove("trend"); weight.set("observations", JSON.valueToTree(List.of(Map.of("date", "2026-10-19", "weight", 71.2))));
        var falseDecrease = new RecordAnalysisNarrative("체중이 줄고 목표에 가까워졌어요.", "식사와 운동 기록을 함께 살펴봤어요.",
                List.of("WEIGHT_CHANGE", "PERIOD_RECORDS"), "다음 점심에는 기록했던 두부 메뉴를 선택해보세요.");
        var single = RecordAnalysisNarrative.input(weighted.toString());
        assertThatThrownBy(() -> RecordAnalysisNarrative.parse(falseDecrease.toJson(), single)).isInstanceOf(IllegalArgumentException.class);
        weight.set("observations", JSON.valueToTree(List.of()));
        var missing = RecordAnalysisNarrative.input(weighted.toString());
        assertThatThrownBy(() -> RecordAnalysisNarrative.parse(falseDecrease.toJson(), missing)).isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest @ValueSource(strings = {
            "체중이 줄었지만 식사와 운동의 효과라고 단정할 수 없어요.",
            "체중 차이를 체지방 감소로 단정할 수 없어요.",
            "체중 변화가 운동 덕분이라고 단정할 수 없어요."
    }) void aScopedCausalCautionIsAllowedButDoesNotAuthorizeAnotherPositiveClaim(String safeCaution) throws Exception {
        ObjectNode safe = object(); safe.put("meaning", safeCaution);
        assertThatCode(() -> RecordAnalysisNarrative.parse(safe.toString(), ALLOWED, false)).doesNotThrowAnyException();
        safe.put("meaning", safeCaution + " 운동 때문에 체중이 줄었어요.");
        assertRejected(safe.toString(), false);
    }

    @ParameterizedTest @ValueSource(strings = {
            "체중이 목표 쪽으로 내려왔고 식사와 운동 기록이 함께 늘었어요.",
            "식사와 운동 기록이 함께 늘었어요.", "식사 기록은 이전 기간보다 늘었어요.",
            "운동은 이전 기간보다 더 자주 남았어요.", "운동 기록의 빈도가 늘었어요.",
            "운동은 이전 기간보다 더 자주 남았습니다."
    }) void ambiguousRecordGrowthAndStiffReportLanguageAreNotAcceptedAsInterpretation(String prose) throws Exception {
        ObjectNode answer = object(); answer.put("meaning", prose);
        assertRejected(answer.toString(), false);
    }

    @Test void weightHeadlineCannotAppendFoodOrExerciseClaimsEvenWithoutExplicitGrowthWords() throws Exception {
        var input = RecordAnalysisNarrative.input(weightEnvelope(true, true, true, "TOWARD", -1));
        var answer = new RecordAnalysisNarrative("체중이 현재 목표에 가까워졌고 식사와 운동을 비교했어요.",
                "기록된 식사 열량 평균은 목표보다 낮았고 운동 시간은 이전 기간보다 늘었어요.",
                List.of("WEIGHT_CHANGE", "PERIOD_RECORDS"), "다음 점심에는 기록한 두부 메뉴를 골라보세요.");
        assertThatThrownBy(() -> RecordAnalysisNarrative.parse(answer.toJson(), input)).isInstanceOf(IllegalArgumentException.class);
        var focused = new RecordAnalysisNarrative("체중이 줄고 현재 목표와의 차이가 좁아졌어요.", answer.meaning(), answer.evidenceIds(), answer.nextStep());
        assertThat(RecordAnalysisNarrative.parse(focused.toJson(), input)).isEqualTo(focused);
    }

    @ParameterizedTest @ValueSource(strings = {
            "다음 점심은 두부 채소 정식이나 연어 덮밥을 고르고 운동은 걷기를 해보세요.",
            "다음 운동은 빠르게 걷기나 실내 자전거를 골라보세요.",
            "다음 점심은 두부 메뉴를 고르고 운동은 걷기를 선택해보세요.",
            "다음 점심은 두부 메뉴 또는 연어 덮밥을 골라보세요.",
            "다음 점심은 두부와 연어 중 하나를 골라보세요.",
            "다음 점심은 두부 메뉴를 고르고, 저녁에는 생선을 먹어보세요."
    }) void nextStepIsOneChoiceNotMultipleMenusExercisesOrTasks(String next) throws Exception {
        ObjectNode answer = object(); answer.put("nextStep", next);
        assertRejected(answer.toString(), false);
    }

    @ParameterizedTest @ValueSource(strings = {
            "다음 점심에는 기록한 두부 채소 정식을 골라보세요.",
            "다음 운동에는 기록한 전신 근력 운동을 선택해보세요.",
            "다음 점심에는 기록한 오트밀과 삶은 달걀을 골라보세요."
    }) void oneRecordedDishCanContainSeveralIngredientsWithoutBecomingSeveralActions(String next) throws Exception {
        ObjectNode answer = object(); answer.put("nextStep", next);
        assertThatCode(() -> RecordAnalysisNarrative.parse(answer.toString(), ALLOWED, false)).doesNotThrowAnyException();
    }

    private static String weightEnvelope(boolean food, boolean exercise, boolean goal, String progress, int sign) throws Exception {
        Map<String, Object> trend = new java.util.LinkedHashMap<>();
        trend.put("recordedDays", 3); trend.put("change", sign); trend.put("goalProgress", progress);
        if (goal) trend.put("goalWeight", 67);
        return JSON.writeValueAsString(Map.of("record", Map.of("context", Map.of("weight", Map.of("trend", trend)),
                        "totals", Map.of("foodRecordCount", food ? 3 : 0, "exerciseRecordCount", exercise ? 3 : 0)),
                "approvedEvidence", List.of(Map.of("id", "WEIGHT_CHANGE", "text", "합성 체중과 목표 비교"),
                        Map.of("id", "PERIOD_RECORDS", "text", "합성 식사와 운동 기록")), "sparse", false));
    }

    private static String envelope(List<?> evidence) throws Exception {
        return JSON.writeValueAsString(Map.of("record", Map.of(), "approvedEvidence", evidence, "sparse", true));
    }
    private static ObjectNode object() throws Exception { return (ObjectNode) JSON.readTree(valid()); }
    private static String valid() throws Exception {
        return JSON.writeValueAsString(new RecordAnalysisNarrative("운동한 날의 식사 선택부터 살펴볼게요.",
                "함께 남긴 식사와 운동이 다음 선택의 단서예요.", List.of("E1", "E2"), "다음 식사는 기록했던 두부 메뉴를 선택지에 넣어보세요."));
    }
    private static void assertRejected(String value, boolean sparse) {
        assertThatThrownBy(() -> RecordAnalysisNarrative.parse(value, ALLOWED, sparse))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("Invalid record-analysis narrative");
    }
}
