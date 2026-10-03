package com.example.myserver.knowledge;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class DefaultHealthKnowledgeRetrieverTest {
    private final ObjectProvider<KnowledgeEmbeddingClient> embeddings = provider();
    private final ObjectProvider<KnowledgeVectorSearch> vectors = provider();
    private final KnowledgeEmbeddingClient embedding = mock(KnowledgeEmbeddingClient.class);
    private final KnowledgeVectorSearch vector = mock(KnowledgeVectorSearch.class);
    private final float[] coordinates = {0.2f, 0.3f, 0.4f};

    @BeforeEach
    void configureLazyDependencies() {
        when(embeddings.getIfAvailable()).thenReturn(embedding);
        when(vectors.getIfAvailable()).thenReturn(vector);
        when(embedding.dimensions()).thenReturn(3);
        when(embedding.model()).thenReturn("test-embedding");
        when(embedding.embed(anyList())).thenReturn(List.of(coordinates));
    }

    @Test
    void constructsWithoutInstantiatingProvidersAndDisabledModeDoesNoWork() {
        DefaultHealthKnowledgeRetriever retriever = retriever(false);
        verifyNoInteractions(embeddings, vectors, embedding, vector);
        assertThat(retriever.retrieve(request(null, null)).status()).isEqualTo(KnowledgeRetrievalStatus.DISABLED);
        verifyNoInteractions(embeddings, vectors, embedding, vector);
    }

    @Test
    void oneKnowledgeCallEmbedsOneGeneralQueryAndPerformsOneVectorSearch() {
        KnowledgeChunk chunk = chunk("A", 0.82, KnowledgeCategory.PHYSICAL_ACTIVITY, KnowledgePopulation.GENERAL_ADULT);
        when(vector.search(any(), any(), any(), anyInt(), anyDouble(), anyString())).thenReturn(List.of(chunk));
        doAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            return List.of(coordinates);
        }).when(embedding).embed(anyList());

        KnowledgeRetrievalResult result = retriever(true).retrieve(request(KnowledgeCategory.PHYSICAL_ACTIVITY, null));

        assertThat(result.status()).isEqualTo(KnowledgeRetrievalStatus.OK);
        assertThat(result.chunks()).containsExactly(chunk);
        verify(embedding).embed(List.of("General adult physical activity guidance."));
        verify(vector).search(coordinates, KnowledgeCategory.PHYSICAL_ACTIVITY,
                KnowledgePopulation.GENERAL_ADULT, 5, 0.65, "test-embedding");
        assertThat(DefaultHealthKnowledgeRetriever.class.getAnnotation(Transactional.class)).isNull();
    }

    @Test
    void limitsTopKAndDefensivelyFiltersThresholdCategoryAndPopulation() {
        List<KnowledgeChunk> candidates = new ArrayList<>();
        candidates.add(chunk("LOW", 0.64, KnowledgeCategory.PHYSICAL_ACTIVITY, KnowledgePopulation.GENERAL_ADULT));
        candidates.add(chunk("EQUAL", 0.65, KnowledgeCategory.PHYSICAL_ACTIVITY, KnowledgePopulation.GENERAL_ADULT));
        candidates.add(chunk("WRONG_CATEGORY", 0.99, KnowledgeCategory.NUTRITION, KnowledgePopulation.GENERAL_ADULT));
        candidates.add(chunk("WRONG_POPULATION", 0.99, KnowledgeCategory.PHYSICAL_ACTIVITY, KnowledgePopulation.CHILD));
        candidates.add(chunk("NAN", Double.NaN, KnowledgeCategory.PHYSICAL_ACTIVITY, KnowledgePopulation.GENERAL_ADULT));
        for (int index = 0; index < 7; index++) {
            candidates.add(chunk("VALID_" + index, 0.70 + index * 0.01, KnowledgeCategory.PHYSICAL_ACTIVITY, KnowledgePopulation.GENERAL_ADULT));
        }
        when(vector.search(any(), any(), any(), anyInt(), anyDouble(), anyString())).thenReturn(candidates);

        KnowledgeRetrievalResult result = retriever(true).retrieve(request(KnowledgeCategory.PHYSICAL_ACTIVITY, 999));

        assertThat(result.chunks()).hasSize(5).extracting(KnowledgeChunk::chunkId)
                .containsExactly("VALID_6", "VALID_5", "VALID_4", "VALID_3", "VALID_2");
        verify(vector).search(coordinates, KnowledgeCategory.PHYSICAL_ACTIVITY,
                KnowledgePopulation.GENERAL_ADULT, 5, 0.65, "test-embedding");
    }

    @Test
    void supportsSmallerCallerLimitAndOptionalCategory() {
        when(vector.search(any(), isNull(), any(), anyInt(), anyDouble(), anyString())).thenReturn(List.of());
        assertThat(retriever(true).retrieve(request(null, 2)).status())
                .isEqualTo(KnowledgeRetrievalStatus.NO_RELEVANT_KNOWLEDGE);
        verify(vector).search(coordinates, null, KnowledgePopulation.GENERAL_ADULT, 2, 0.65, "test-embedding");
    }

    @Test
    void unrelatedPrivateAndUnsupportedRequestsNeverCreateProviders() {
        DefaultHealthKnowledgeRetriever retriever = retriever(true);
        assertThat(retriever.retrieve(new KnowledgeRetrievalRequest("알고리즘", null, KnowledgePopulation.GENERAL_ADULT, 5)).status())
                .isEqualTo(KnowledgeRetrievalStatus.OUT_OF_SCOPE);
        assertThat(retriever.retrieve(new KnowledgeRetrievalRequest("체중 70kg", null, KnowledgePopulation.GENERAL_ADULT, 5)).status())
                .isEqualTo(KnowledgeRetrievalStatus.INVALID_REQUEST);
        assertThat(retriever.retrieve(new KnowledgeRetrievalRequest("운동", null, KnowledgePopulation.PREGNANCY, 5)).status())
                .isEqualTo(KnowledgeRetrievalStatus.OUT_OF_SCOPE);
        assertThat(retriever.retrieve(null).status()).isEqualTo(KnowledgeRetrievalStatus.INVALID_REQUEST);
        verifyNoInteractions(embeddings, vectors, embedding, vector);
    }

    @ParameterizedTest
    @ValueSource(strings = {"운동화 밑창 제조 공정 알려줘.", "운동복 브랜드 추천해줘.", "다익스트라 알고리즘 알려줘.",
            "유클리드 기하학 알려줘.", "주식 투자 방법 알려줘.", "운동이라는 문자열을 Java에서 찾는 방법 알려줘.",
            "식품 영양 표시를 인쇄하는 잉크의 건조 공정은 어떻게 되나요?"})
    void semanticHardNegativesHaveZeroEmbeddingAndVectorCalls(String query) {
        KnowledgeRetrievalResult result = retriever(true).retrieve(new KnowledgeRetrievalRequest(query,
                null, KnowledgePopulation.GENERAL_ADULT, null));
        assertThat(result.status()).isEqualTo(KnowledgeRetrievalStatus.OUT_OF_SCOPE);
        assertThat(result.chunks()).isEmpty();
        verifyNoInteractions(embeddings, vectors, embedding, vector);
    }

    @Test
    void unsupportedExactSwimClaimDoesNotPerformGenericActivityRetrieval() {
        KnowledgeRetrievalResult result = retriever(true).retrieve(new KnowledgeRetrievalRequest(
                "성인이 수영 1km를 몇 분 안에 완주해야 하는지 HHS 공식 기준으로 알려줘.",
                null, KnowledgePopulation.GENERAL_ADULT, null));
        assertThat(result.status()).isEqualTo(KnowledgeRetrievalStatus.NO_RELEVANT_KNOWLEDGE);
        verifyNoInteractions(embeddings, vectors, embedding, vector);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "나는 어제 치킨 두 조각을 먹었어. 식단을 어떻게 조절할까?",
            "지난 주 달리기를 세 번 했고 오늘은 쉬었어. 운동 조언",
            "I ate pizza for breakfast today. What nutrition advice can you give?",
            "My body weight is seventy kilograms and I walk three days a week",
            "김민수의 2026-09-19 식단: 라면 1개 운동: 달리기 30분"})
    void neverEmbedsPrivateNarrativeEvenWhenTheHeuristicCannotRecognizeIt(String syntheticPrivateQuery) {
        KnowledgeQueryPolicy policy = new KnowledgeQueryPolicy();
        var request = new KnowledgeRetrievalRequest(syntheticPrivateQuery, null, KnowledgePopulation.GENERAL_ADULT, null);
        // These deliberately evade the cheap rejection heuristic. Projection, not regex or model
        // obedience, must ensure that no personal narrative reaches the embedding provider.
        assertThat(policy.evaluate(request)).isEqualTo(KnowledgeRetrievalStatus.OK);
        when(vector.search(any(), isNull(), any(), anyInt(), anyDouble(), anyString())).thenReturn(List.of());
        assertThat(retriever(true).retrieve(request).status()).isEqualTo(KnowledgeRetrievalStatus.NO_RELEVANT_KNOWLEDGE);
        @SuppressWarnings("unchecked") ArgumentCaptor<List<String>> inputs = ArgumentCaptor.forClass(List.class);
        verify(embedding).embed(inputs.capture());
        assertThat(inputs.getValue()).containsExactly(policy.embeddingText(syntheticPrivateQuery));
        assertThat(inputs.getValue().get(0)).doesNotContain(syntheticPrivateQuery, "치킨", "어제", "지난", "세 번",
                "pizza", "breakfast", "seventy", "three days", "김민수", "2026", "라면", "30");
        verify(vector).search(coordinates, null, KnowledgePopulation.GENERAL_ADULT, 5, 0.65, "test-embedding");
    }

    @Test
    void unavailableVectorBeanAvoidsPaidEmbedding() {
        when(vectors.getIfAvailable()).thenReturn(null);
        KnowledgeRetrievalResult result = retriever(true).retrieve(request(null, null));
        assertThat(result.status()).isEqualTo(KnowledgeRetrievalStatus.KNOWLEDGE_DB_UNAVAILABLE);
        assertThat(result.chunks()).isEmpty();
        verifyNoInteractions(embeddings, embedding, vector);
    }

    @Test
    void missingEmbeddingIsDistinguishedFromDatabaseFailure() {
        when(embeddings.getIfAvailable()).thenReturn(null);
        assertThat(retriever(true).retrieve(request(null, null)).status())
                .isEqualTo(KnowledgeRetrievalStatus.EMBEDDING_UNAVAILABLE);
        verifyNoInteractions(embedding, vector);
    }

    @Test
    void providerExceptionReturnsTypedEmptyStatusWithoutLeakingMessage() {
        when(embedding.embed(anyList())).thenThrow(new IllegalStateException("PRIVATE_PROVIDER_ERROR"));
        KnowledgeRetrievalResult result = retriever(true).retrieve(request(null, null));
        assertThat(result.status()).isEqualTo(KnowledgeRetrievalStatus.EMBEDDING_UNAVAILABLE);
        assertThat(result.chunks()).isEmpty();
        assertThat(result.toString()).doesNotContain("PRIVATE_PROVIDER_ERROR");
        verifyNoInteractions(vector);
    }

    @Test
    void rejectsMalformedEmbeddingWithoutVectorQuery() {
        for (List<float[]> batch : List.of(List.<float[]>of(), List.of(new float[]{1, 2}),
                List.of(new float[]{1, 2, Float.NaN}), List.of(new float[]{0, 0, 0}), List.of(coordinates, coordinates))) {
            when(embedding.embed(anyList())).thenReturn(batch);
            assertThat(retriever(true).retrieve(request(null, null)).status())
                    .isEqualTo(KnowledgeRetrievalStatus.EMBEDDING_UNAVAILABLE);
        }
        verifyNoInteractions(vector);
    }

    @Test
    void vectorFailureReturnsDedicatedEmptyStatusWithoutRetryingOrMutation() {
        when(vector.search(any(), any(), any(), anyInt(), anyDouble(), anyString()))
                .thenThrow(new IllegalStateException("PRIVATE_DB_CONNECTION_STRING"));
        KnowledgeRetrievalResult result = retriever(true).retrieve(request(KnowledgeCategory.PHYSICAL_ACTIVITY, null));
        assertThat(result.status()).isEqualTo(KnowledgeRetrievalStatus.KNOWLEDGE_DB_UNAVAILABLE);
        assertThat(result.chunks()).isEmpty();
        assertThat(result.toString()).doesNotContain("PRIVATE_DB_CONNECTION_STRING");
        verify(embedding).embed(anyList());
        verify(vector).search(any(), any(), any(), anyInt(), anyDouble(), anyString());
    }

    @Test
    void emptyEqualAndBelowThresholdAreNormalNoRelevantKnowledgeResults() {
        when(vector.search(any(), any(), any(), anyInt(), anyDouble(), anyString()))
                .thenReturn(List.of())
                .thenReturn(List.of(chunk("LOW", 0.649, KnowledgeCategory.NUTRITION, KnowledgePopulation.GENERAL_ADULT)))
                .thenReturn(List.of(chunk("EQUAL", 0.65, KnowledgeCategory.NUTRITION, KnowledgePopulation.GENERAL_ADULT)));
        for (int index = 0; index < 3; index++) {
            KnowledgeRetrievalResult result = retriever(true).retrieve(request(KnowledgeCategory.NUTRITION, null));
            assertThat(result.status()).isEqualTo(KnowledgeRetrievalStatus.NO_RELEVANT_KNOWLEDGE);
            assertThat(result.chunks()).isEmpty();
        }
    }

    @Test
    void validatesConfigurationWithoutTouchingDependencies() {
        assertThatThrownBy(() -> new DefaultHealthKnowledgeRetriever(new KnowledgeQueryPolicy(), embeddings, vectors, true, 0, 5, 0.65))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new DefaultHealthKnowledgeRetriever(new KnowledgeQueryPolicy(), embeddings, vectors, true, 5, 4, 0.65))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new DefaultHealthKnowledgeRetriever(new KnowledgeQueryPolicy(), embeddings, vectors, true, 5, 5, Double.NaN))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(embeddings, vectors, embedding, vector);
    }

    @Test
    void immutableResultDoesNotAllowChunksOnFailure() {
        KnowledgeChunk chunk = chunk("A", 0.9, KnowledgeCategory.NUTRITION, KnowledgePopulation.GENERAL_ADULT);
        List<KnowledgeChunk> source = new ArrayList<>(List.of(chunk));
        KnowledgeRetrievalResult result = new KnowledgeRetrievalResult(KnowledgeRetrievalStatus.OK, source);
        source.clear();
        assertThat(result.chunks()).containsExactly(chunk);
        assertThatThrownBy(() -> result.chunks().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> new KnowledgeRetrievalResult(KnowledgeRetrievalStatus.DISABLED, List.of(chunk)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private DefaultHealthKnowledgeRetriever retriever(boolean enabled) {
        return new DefaultHealthKnowledgeRetriever(new KnowledgeQueryPolicy(), embeddings, vectors, enabled, 5, 5, 0.65);
    }

    private static KnowledgeRetrievalRequest request(KnowledgeCategory category, Integer limit) {
        return new KnowledgeRetrievalRequest("성인 운동 권장량", category, KnowledgePopulation.GENERAL_ADULT, limit);
    }

    private static KnowledgeChunk chunk(String id, double score, KnowledgeCategory category, KnowledgePopulation population) {
        KnowledgeSource source = new KnowledgeSource("SOURCE_" + id, "공식 문서", "공공 기관",
                "https://example.org/official", LocalDate.of(2023, 1, 1), "2023", "ko", category, population, "test");
        return new KnowledgeChunk(id, source, "성인 > 기본 원칙", 12, 13, "검색된 공공 지침 내용", "hash-" + id, score);
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> provider() {
        return mock(ObjectProvider.class);
    }
}
