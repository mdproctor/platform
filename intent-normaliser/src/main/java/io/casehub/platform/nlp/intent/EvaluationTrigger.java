package io.casehub.platform.nlp.intent;

import java.util.Objects;

public class EvaluationTrigger {

    private final CompositionGraphStore store;
    private final double evaluationThreshold;
    private final int maxEvaluationAttempts;

    public EvaluationTrigger(CompositionGraphStore store, double evaluationThreshold) {
        this(store, evaluationThreshold, 3);
    }

    public EvaluationTrigger(CompositionGraphStore store, double evaluationThreshold,
                              int maxEvaluationAttempts) {
        this.store = Objects.requireNonNull(store);
        this.evaluationThreshold = evaluationThreshold;
        this.maxEvaluationAttempts = maxEvaluationAttempts;
    }

    public boolean checkThreshold(String candidateId) {
        return store.findCandidate(candidateId)
            .filter(c -> c.state() == CandidateState.ACTIVE)
            .filter(c -> c.scores().coherence() == null)
            .filter(c -> c.scores().compositeScore() >= evaluationThreshold)
            .filter(c -> c.evaluationAttempts() < maxEvaluationAttempts)
            .map(c -> {
                store.updateState(candidateId, CandidateState.EVALUATING);
                return true;
            })
            .orElse(false);
    }
}
