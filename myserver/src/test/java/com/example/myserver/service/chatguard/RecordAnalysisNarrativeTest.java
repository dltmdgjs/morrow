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
