package com.example.myserver.knowledge;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.springframework.ai.embedding.Embedding;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingOptions;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.embedding.EmbeddingResponse;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** One bounded Spring AI batch per invocation; retries and ingestion are explicit caller decisions. */
public final class SpringAiKnowledgeEmbeddingClient implements KnowledgeEmbeddingClient {
    public static final int MAX_BATCH_SIZE = 32;
    public static final int MAX_TEXT_CHARACTERS = 4000;
    private final ObjectProvider<EmbeddingModel> models;
    private final String model;
    private final int dimensions;

    public SpringAiKnowledgeEmbeddingClient(ObjectProvider<EmbeddingModel> models,
            String model, int dimensions) {
        KnowledgeValidation.model(model);
        KnowledgeValidation.dimensions(dimensions);
        this.models = models;
        this.model = model;
        this.dimensions = dimensions;
    }

    @Override
    public List<float[]> embed(List<String> texts) {
        if (texts == null || texts.size() > MAX_BATCH_SIZE) {
            throw new IllegalArgumentException("Knowledge embedding batch must contain at most 32 texts");
        }
        if (texts.isEmpty()) {
            return List.of();
        }
        List<String> inputs = new ArrayList<>(texts.size());
        for (String text : texts) {
            inputs.add(KnowledgeValidation.text(text, "embedding input", MAX_TEXT_CHARACTERS));
        }
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Knowledge embedding must run outside a database transaction");
        }
        long started = System.nanoTime();
        try {
            EmbeddingModel provider = models.getIfAvailable();
            if (provider == null) {
                throw new KnowledgeEmbeddingUnavailableException();
            }
            com.example.myserver.service.chatguard.ChatAttemptAudit.countCurrent("embeddingCalls");
            EmbeddingResponse response = provider.call(new EmbeddingRequest(List.copyOf(inputs),
                    EmbeddingOptions.builder().model(model).dimensions(dimensions).build()));
            if (response == null || response.getResults() == null
                    || response.getResults().size() != inputs.size()) {
                throw new KnowledgeEmbeddingUnavailableException();
            }
            float[][] ordered = new float[inputs.size()][];
            for (Embedding result : response.getResults()) {
                if (result == null || result.getIndex() == null || result.getIndex() < 0
                        || result.getIndex() >= ordered.length || ordered[result.getIndex()] != null) {
                    throw new KnowledgeEmbeddingUnavailableException();
                }
                KnowledgeValidation.vector(result.getOutput(), dimensions);
                ordered[result.getIndex()] = result.getOutput().clone();
            }
            return List.copyOf(Arrays.asList(ordered));
        } catch (KnowledgeEmbeddingUnavailableException safe) {
            throw safe;
        } catch (RuntimeException providerFailure) {
            // Provider exceptions can include response bodies or URLs. Do not retain them in logs.
            throw new KnowledgeEmbeddingUnavailableException();
        } finally {
            com.example.myserver.service.chatguard.ChatAttemptAudit.timingCurrent("embeddingMs", System.nanoTime() - started);
        }
    }

    @Override public String model() { return model; }
    @Override public int dimensions() { return dimensions; }
}
