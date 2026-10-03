package com.example.myserver.knowledge.eval;

import com.example.myserver.knowledge.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class PlannedKnowledgeRetrieverTest {
    private final List<KnowledgeRetrievalRequest> submitted = new ArrayList<>();
    private final PlannedKnowledgeRetriever pipeline = new PlannedKnowledgeRetriever(request -> {
                submitted.add(request);
                return KnowledgeRetrievalResult.empty(KnowledgeRetrievalStatus.NO_RELEVANT_KNOWLEDGE);
            });

    @Test
    void usesExactlyThePlannersFixedPublicConceptAndRetainsRequestedTopK() {
        pipeline.retrieve(request("성인은 일주일에 얼마나 운동하는 것이 권장되나요?", null, 3));
        assertThat(submitted).containsExactly(new KnowledgeRetrievalRequest(
                PublicSupportIntent.WEEKLY_AEROBIC_RECOMMENDATION.publicConcept(),
                KnowledgeCategory.PHYSICAL_ACTIVITY, KnowledgePopulation.GENERAL_ADULT, 3));
    }

    @Test
    void keepsAnExplicitInputCategoryButDoesNotReinterpretItAsAGoldLabel() {
        pipeline.retrieve(request("성인의 균형 잡힌 식단 원칙", KnowledgeCategory.NUTRITION, 5));
        assertThat(submitted).singleElement().satisfies(item -> {
            assertThat(item.category()).isEqualTo(KnowledgeCategory.NUTRITION);
            assertThat(item.query()).isEqualTo(PublicSupportIntent.BALANCED_DIET.publicConcept());
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"운동화 밑창 제조 공정", "식품 영양 표시 인쇄 잉크 공정",
            "운동이라는 문자열을 Java에서 찾는 방법", "66세 운동 지침", "운동 중 가슴 통증 진단"})
    void blocksNonRetrievableInputsBeforeDelegating(String question) {
        assertThat(pipeline.retrieve(request(question, null, 5)).status()).isEqualTo(KnowledgeRetrievalStatus.OUT_OF_SCOPE);
        assertThat(submitted).isEmpty();
    }

    @Test
    void unsupportedPerformanceQuestionIsNotChangedToWeeklyRecommendation() {
        assertThat(pipeline.retrieve(request("성인 수영 1km 완주 속도 공식 기준", null, 5)).status())
                .isEqualTo(KnowledgeRetrievalStatus.NO_RELEVANT_KNOWLEDGE);
        assertThat(submitted).isEmpty();
    }

    @Test
    void directPrivateEvaluationInputsRemainRejectedRatherThanBeingSilentlyRewritten() {
        assertThat(pipeline.retrieve(request("체중 70kg인 회원의 이번 주 운동 기록", null, 5)).status())
                .isEqualTo(KnowledgeRetrievalStatus.INVALID_REQUEST);
        assertThat(submitted).isEmpty();
    }

    @Test
    void nullInvalidAndUnsupportedPopulationInputsDoNotCallTheRetriever() {
        assertThat(pipeline.retrieve(null).status()).isEqualTo(KnowledgeRetrievalStatus.INVALID_REQUEST);
        assertThat(pipeline.retrieve(request("운동", null, 0)).status()).isEqualTo(KnowledgeRetrievalStatus.INVALID_REQUEST);
        assertThat(submitted).isEmpty();
    }

    private static KnowledgeRetrievalRequest request(String query, KnowledgeCategory category, int topK) {
        return new KnowledgeRetrievalRequest(query, category, KnowledgePopulation.GENERAL_ADULT, topK);
    }
}
