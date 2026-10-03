package com.example.myserver.service;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

class AiFeedbackPromptPolicyTest {
    private final String prompt = loadPrompt();

    @Test void keepsMedicalSafetyBoundary() {
        assertPolicyContainsConcepts("MEDICAL_SAFETY",
                "의학적.*진단", "질병.*추정", "약(물| 복용).*지시", "치료.*(판단|제시)",
                "(제공되지 않은|임의).*(수치|기준)", "극단적인.*(식단|운동)");
        assertPolicyContainsConcepts("OUTPUT",
                "summary", "weightFeedback", "nutritionFeedback", "exerciseFeedback", "dataQualityMessage",
                "한국어", "1\\s*~\\s*3문장");
    }

    @Test void restrictsInferenceOnlyWhenDataIsInsufficient() {
        assertPolicyContainsConcepts("WEIGHT",
                "0일", "1일", "INSUFFICIENT_DATA", "(변화|추세)", "(제한|설명하지 않|만들지 않)",
                "1일.*startWeight.*latestWeight.*(같|동일).*(변화가 없|STABLE).*표현하지 않");
        assertPolicyContainsConcepts("NUTRITION",
                "기록률.*낮", "기간 전체 일평균", "실제 일일 섭취량", "기록된 날 기준");
        assertPolicyContainsConcepts("EXERCISE",
                "기록.*적", "운동 부족", "단정하지 않");
    }

    @Test void requiresDirectFactBasedFeedbackWhenDataIsSufficient() {
        assertPolicyContainsConcepts("SUFFICIENCY",
                "7/7일", "100%", "충분한 데이터", "직접 확인", "(명확|적극)", "수치", "변화", "추세", "패턴");
        assertPolicyContainsConcepts("WEIGHT",
                "UP", "DOWN", "STABLE", "원시 enum.*그대로 노출하지", "자연스러운 한국어");
    }

    @Test void allowsPositiveFeedbackForConsistentRecordingWithoutExaggeration() {
        assertPolicyContainsConcepts("RECORDING_COACHING",
                "기록 습관", "꾸준", "(긍정|격려)", "(과장|완벽|최고)");
        assertPolicyContainsConcepts("PRIORITY",
                "전체 응답", "가벼운 실천 제안", "한 번 제공");
    }

    @Test void allowsObjectiveComparisonAgainstConfiguredGoals() {
        assertPolicyContainsConcepts("GOAL_COMPARISON",
                "목표.*(차이|대비)", "객관적", "차이가 크면", "nutritionFeedback",
                "빠진.*(음식|간식|음료)", "제안.*한 번 제공", "새로운.*기준", "임의");
    }

    @Test void preventsRepeatedDisclaimersAndLeadsWithObservableFacts() {
        assertPolicyContainsConcepts("DISCLAIMER_STYLE",
                "객관적 사실.*먼저", "면책.*반복하지 않", "부족한.*특정 항목", "모든.*(필드|섹션).*면책");
    }

    @Test void definesDataQualityMessageForBothSufficientAndSparseData() {
        assertPolicyContainsConcepts("DATA_QUALITY",
                "dataQualityMessage", "경고 전용.*아니", "충분.*(긍정|해석|비교)", "부족.*(제한|추가)");
    }

    @Test void requiresExerciseDurationAndBurnedCaloriesInActiveCoaching() {
        assertPolicyContainsConcepts("EXERCISE",
                "운동 일수", "운동 횟수", "운동 시간", "소모 칼로리", "적극.*활용");
    }

    @Test void prioritizesCurrentVersusPreviousComparisonOnlyWhenComparable() {
        assertPolicyContainsConcepts("PERIOD_COMPARISON",
                "현재 7일", "이전 7일", "비교 가능한 값.*모두",
                "두 기간의 차이.*변화 방향.*우선", "현재 기간 값에서 이전 기간 값.*뺀",
                "데이터 없음.*변화율.*억지로 만들지", "기록의 비교");
    }

    @Test void explicitlyForbidsCausalClaimsFromConcurrentChanges() {
        assertPolicyContainsConcepts("NO_CAUSALITY",
                "같은 기간.*함께 변", "원인과 결과 관계.*단정하지",
                "함께 관찰된 사실.*설명", "때문에.*발생.*표현하지 않");
    }

    @Test void limitsDailyPatternInferenceAndPreservesMissingVersusZero() {
        assertPolicyContainsConcepts("DAILY_PATTERN",
                "최근 7일", "순서, 반복과 분포", "기록이 없는 날짜",
                "실제 섭취량 0", "실제 운동 0", "소수.*과도하게 만들지");
    }

    @Test void permitsFoodFrequencyDescriptionWithoutHealthClassification() {
        assertPolicyContainsConcepts("FOOD_PATTERN",
                "식사 유형별 기록일", "음식 이름·빈도", "건강식, 비건강식",
                "자동 분류하지", "식사를 거른.*단정하지");
    }

    @Test void permitsExerciseTypePatternsWithoutInventedStandards() {
        assertPolicyContainsConcepts("EXERCISE_PATTERN",
                "운동 종류별 횟수", "총 시간", "소모 칼로리", "분류를 새로 만들",
                "철자나 표기.*동의어.*오타.*단정하지",
                "부족하다고 평가하지", "권장 횟수, 시간, 비율", "임의로 제시하지");
    }

    @Test void selectsMeaningfulPatternsInsteadOfEnumeratingEveryNumber() {
        assertPolicyContainsConcepts("SELECTION",
                "모든 숫자와 목록.*나열하지", "의미 있는 비교, 변화와 반복 패턴.*선택",
                "단순 현재값 재진술보다 비교 정보.*우선", "같은 사실.*반복하지 않");
    }

    private void assertPolicyContainsConcepts(String policyId, String... conceptPatterns) {
        String section = policySection(policyId);
        for (String conceptPattern : conceptPatterns) {
            assertThat(section)
                    .as("POLICY:%s must express concept /%s/", policyId, conceptPattern)
                    .containsPattern(Pattern.compile(conceptPattern, Pattern.DOTALL));
        }
    }

    private String policySection(String policyId) {
        String marker = "[POLICY:" + policyId + "]";
        int markerStart = prompt.indexOf(marker);
        assertThat(markerStart)
                .as("prompt must contain stable policy section %s", marker)
                .isGreaterThanOrEqualTo(0);

        int bodyStart = markerStart + marker.length();
        int nextMarker = prompt.indexOf("[POLICY:", bodyStart);
        return prompt.substring(bodyStart, nextMarker < 0 ? prompt.length() : nextMarker);
    }

    private static String loadPrompt() {
        try {
            return new ClassPathResource("prompts/ai-health-feedback-system.txt")
                    .getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
