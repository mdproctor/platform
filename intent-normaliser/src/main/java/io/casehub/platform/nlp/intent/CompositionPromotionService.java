package io.casehub.platform.nlp.intent;

import java.util.List;
import java.util.Objects;

public class CompositionPromotionService {

    private final CompositionGraphStore graphStore;
    private final PromotionPipeline pipeline;

    public CompositionPromotionService(CompositionGraphStore graphStore,
                                        PromotionPipeline pipeline) {
        this.graphStore = Objects.requireNonNull(graphStore);
        this.pipeline = Objects.requireNonNull(pipeline);
    }

    public List<PromotableCandidate> listPromotable(String namespace, String tenancyId) {
        return graphStore.findByNamespace(namespace, tenancyId, CandidateState.PROMOTABLE, 100)
            .stream()
            .map(c -> new PromotableCandidate(c.id(), c.namespace(),
                c.components().stream().map(ComponentRef::intentName).toList(),
                c.scores().compositeScore(), c.scores().coherence(), null))
            .toList();
    }

    public PromotionResult approve(String candidateId) {
        return pipeline.promote(candidateId);
    }

    public void reject(String candidateId) {
        graphStore.updateState(candidateId, CandidateState.REJECTED);
    }
}
