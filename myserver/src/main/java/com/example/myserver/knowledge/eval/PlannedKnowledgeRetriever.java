package com.example.myserver.knowledge.eval;

import com.example.myserver.knowledge.*;

/** Explicit 4.8.1 evaluation adapter, not a second production retrieval bean. Gold labels are untouched. */
public final class PlannedKnowledgeRetriever implements HealthKnowledgeRetriever {
    private final HealthKnowledgeRetriever delegate;
    private final KnowledgeQueryPolicy policy = new KnowledgeQueryPolicy();
    private final KnowledgeSearchIntentPlanner planner = new KnowledgeSearchIntentPlanner();
    public PlannedKnowledgeRetriever(HealthKnowledgeRetriever delegate) { this.delegate = delegate; }
    @Override public KnowledgeRetrievalResult retrieve(KnowledgeRetrievalRequest request) {
        KnowledgeRetrievalStatus checked = policy.evaluate(request);
        if (checked != KnowledgeRetrievalStatus.OK) return KnowledgeRetrievalResult.empty(checked);
        var intent = planner.plan(request.query());
        if (!intent.shouldSearch()) return KnowledgeRetrievalResult.empty(intent.decision() == KnowledgeSearchIntent.Decision.OUT_OF_SCOPE
                ? KnowledgeRetrievalStatus.OUT_OF_SCOPE : KnowledgeRetrievalStatus.NO_RELEVANT_KNOWLEDGE);
        return delegate.retrieve(new KnowledgeRetrievalRequest(intent.publicConcept(),
                request.category() == null ? intent.category() : request.category(), request.population(), request.topK()));
    }
}
