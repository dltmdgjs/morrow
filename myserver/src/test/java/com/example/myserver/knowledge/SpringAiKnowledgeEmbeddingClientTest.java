package com.example.myserver.knowledge;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.embedding.*;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.support.TransactionSynchronizationManager;

class SpringAiKnowledgeEmbeddingClientTest {
    private final EmbeddingModel provider = mock(EmbeddingModel.class);
    @SuppressWarnings("unchecked")
    private final ObjectProvider<EmbeddingModel> models = mock(ObjectProvider.class);
    private final SpringAiKnowledgeEmbeddingClient client =
            new SpringAiKnowledgeEmbeddingClient(models, "test-embedding", 3);

    @BeforeEach void available() { when(models.getIfAvailable()).thenReturn(provider); }
    @AfterEach void clearTransactions() { TransactionSynchronizationManager.clear(); }

    @Test void usesOneBatchWithExplicitModelDimensionsAndRestoresResponseOrder() {
        float[] second = {0, 1, 0};
        when(provider.call(any())).thenReturn(new EmbeddingResponse(List.of(
                new Embedding(second, 1), new Embedding(new float[]{1, 0, 0}, 0))));
        List<float[]> result = client.embed(List.of("공식 운동 지침", "공식 식사 지침"));
        assertThat(result.get(0)).containsExactly(1, 0, 0);
        assertThat(result.get(1)).containsExactly(0, 1, 0);
        second[1] = 99;
        assertThat(result.get(1)).containsExactly(0, 1, 0);
        ArgumentCaptor<EmbeddingRequest> request = ArgumentCaptor.forClass(EmbeddingRequest.class);
        verify(provider, times(1)).call(request.capture());
        assertThat(request.getValue().getInstructions()).hasSize(2);
        assertThat(request.getValue().getOptions().getModel()).isEqualTo("test-embedding");
        assertThat(request.getValue().getOptions().getDimensions()).isEqualTo(3);
    }

    @Test void emptyBatchDoesNotCallProvider() {
        assertThat(client.embed(List.of())).isEmpty();
        verifyNoInteractions(provider);
    }

    @Test void rejectsOversizedBatchBlankAndOversizedTextBeforeProvider() {
        assertThatThrownBy(() -> client.embed(Collections.nCopies(33, "공식 지침"))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> client.embed(List.of(" "))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> client.embed(List.of("x".repeat(4001)))).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(provider);
    }

    @Test void providerCannotRunInsideTransaction() {
        TransactionSynchronizationManager.setActualTransactionActive(true);
        assertThatThrownBy(() -> client.embed(List.of("공식 지침"))).isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(provider);
    }

    @Test void missingProviderReturnsSafeUnavailable() {
        when(models.getIfAvailable()).thenReturn(null);
        assertThatThrownBy(() -> client.embed(List.of("공식 지침"))).isInstanceOf(KnowledgeEmbeddingUnavailableException.class);
        verifyNoInteractions(provider);
    }

    @Test void neverRetriesOrExposesProviderBody() {
        when(provider.call(any())).thenThrow(new IllegalStateException("secret-provider-response"));
        assertThatThrownBy(() -> client.embed(List.of("공식 지침")))
                .isInstanceOf(KnowledgeEmbeddingUnavailableException.class).hasMessageNotContaining("secret").hasNoCause();
        verify(provider, times(1)).call(any());
    }

    @Test void rejectsWrongDimensionsAndNonFiniteVectors() {
        when(provider.call(any())).thenReturn(new EmbeddingResponse(List.of(new Embedding(new float[]{1, 0}, 0))));
        assertThatThrownBy(() -> client.embed(List.of("공식 지침"))).isInstanceOf(KnowledgeEmbeddingUnavailableException.class);
        when(provider.call(any())).thenReturn(new EmbeddingResponse(List.of(new Embedding(new float[]{Float.NaN, 0, 1}, 0))));
        assertThatThrownBy(() -> client.embed(List.of("공식 지침"))).isInstanceOf(KnowledgeEmbeddingUnavailableException.class);
    }

    @Test void rejectsMissingAndDuplicateResponseIndices() {
        when(provider.call(any())).thenReturn(new EmbeddingResponse(List.of(new Embedding(new float[]{1, 0, 0}, 0))));
        assertThatThrownBy(() -> client.embed(List.of("첫 문서", "둘째 문서"))).isInstanceOf(KnowledgeEmbeddingUnavailableException.class);
        when(provider.call(any())).thenReturn(new EmbeddingResponse(List.of(
                new Embedding(new float[]{1, 0, 0}, 0), new Embedding(new float[]{0, 1, 0}, 0))));
        assertThatThrownBy(() -> client.embed(List.of("첫 문서", "둘째 문서"))).isInstanceOf(KnowledgeEmbeddingUnavailableException.class);
    }
}
