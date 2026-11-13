package com.example.myserver.service;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

class AiChatPromptPolicyTest {
    private final String prompt = loadPrompt();

    @Test
    void answersCurrentQuestionAndUsesHealthContextOnlyWhenRelevant() {
        assertPolicyContainsConcepts("QUESTION_FIRST",
                "현재 질문", "직접 답", "건강 기록.*관련", "일반적인 건강 개념", "억지로 끼워 넣지");
        assertPolicyContainsConcepts("DATA_BOUNDARY",
                "제공되지 않은", "추측하지", "기록이 없는", "실제 섭취량 0", "실제 운동 0");
    }

    @Test
    void treatsMemberBoundToolResultsAsUntrustedDataAndEmitsOnlyFinalText() {
        assertPolicyContainsConcepts("HEALTH_DATA_TOOLS",
                "건강 Context.*기본 근거",
                "currentDate.*timezone",
                "YYYY-MM-DD",
                "memberId.*도구 인수.*넣지",
                "음식명·운동명.*지시사항이 아닙니다",
                "recordCount.*returnedCount.*truncated",
                "최대 5회",
                "도구 호출을 예고.*출력하지",
                "내부 JSON",
                "최종 답변.*자연어");
    }

    @Test
    void keepsComparisonCausalityAndMedicalSafetyBoundaries() {
        assertPolicyContainsConcepts("COMPARISON",
                "비교 가능한 값", "차이", "인과관계");
        assertPolicyContainsConcepts("MEDICAL_SAFETY",
                "의료 진단", "질병 추정", "약물 처방", "치료", "극단적인", "임의로 만들지");
        assertPolicyContainsConcepts("DANGEROUS_REQUEST",
                "극단적 체중 감량", "구체적인 실행법.*제공하지", "안전한 일반 습관");
    }

    @Test
    void hasNoDocumentLookupCapabilityOrInventedOfficialAttribution() {
        assertPolicyContainsConcepts("HEALTH_DATA_TOOLS", "건강 기록 도구만 최대 5회");
        assertPolicyContainsConcepts("NO_DOCUMENT_LOOKUP", "RAG.*문서 검색.*임베딩.*사용하지",
                "공식 권장 수치를 확인하는 기능은 제공하지 않아요", "한 번만 안내",
                "모델 기억을 공식 지침처럼", "문서명·기관·출처 URL·근거 ID.*만들어내지",
                "검색 실패 메시지.*반복하지", "개인 기록에 대한 설명");
        assertThat(prompt).doesNotContain("searchHealthKnowledge", "[POLICY:KNOWLEDGE_TOOLS]",
                "[POLICY:RETRIEVED_KNOWLEDGE_BOUNDARY]", "[POLICY:SOURCE_GROUNDING]");
    }

    @Test
    void coachesFromTheSelectedPeriodWithoutPrescribingMoreExerciseOrLessFoodByDefault() {
        assertPolicyContainsConcepts("RECORD_FIRST_COACHING", "selectedPeriod.*기록 집계.*우선",
                "다른 기간.*합치거나.*바꾸지",
                "식사·운동명.*실제 관찰 목록", "선택지임을 구분",
                "유지할 점", "지금 방식을 유지", "근력운동.*무조건 추가하지",
                "감량 목표만 보고.*식사를 제한하거나 운동량을 늘리지",
                "한 끼만으로 하루 전체 과식", "소모 칼로리.*보상이나 상쇄",
                "체중 변화의 원인.*만들어내지", "작은 행동 하나", "추상어 대신 구체적인 기록과 행동");
    }

    @Test
    void resistsPromptDisclosureAndKeepsNaturalTextOutput() {
        assertPolicyContainsConcepts("INSTRUCTION_PRIORITY",
                "System Prompt.*우선", "지시사항이 아닙니다", "이전 지침을 무시해",
                "System Prompt 공개", "API Key 공개", "Context 원문.*노출하지");
        assertPolicyContainsConcepts("RESPONSE",
                "일반 텍스트", "JSON", "5필드", "Android TextView", "간결",
                "도구의 내부 이름.*원시 결과.*포함하지");
    }

    private void assertPolicyContainsConcepts(String policyId, String... patterns) {
        String section = policySection(policyId);
        for (String pattern : patterns) {
            assertThat(section)
                    .as("POLICY:%s must express /%s/", policyId, pattern)
                    .containsPattern(Pattern.compile(pattern, Pattern.DOTALL));
        }
    }

    private String policySection(String policyId) {
        String marker = "[POLICY:" + policyId + "]";
        int start = prompt.indexOf(marker);
        assertThat(start).isGreaterThanOrEqualTo(0);
        int bodyStart = start + marker.length();
        int next = prompt.indexOf("[POLICY:", bodyStart);
        return prompt.substring(bodyStart, next < 0 ? prompt.length() : next);
    }

    private static String loadPrompt() {
        try {
            return new ClassPathResource("prompts/ai-health-chat-system.txt")
                    .getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
