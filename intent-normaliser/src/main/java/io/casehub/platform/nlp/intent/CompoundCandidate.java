package io.casehub.platform.nlp.intent;

import io.casehub.platform.api.nlp.CompositionMode;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;

public record CompoundCandidate(String id, String namespace, String tenancyId,
                                List<ComponentRef> components, CompositionMode mode,
                                CandidateScores scores, CandidateState state,
                                int evaluationAttempts,
                                Set<ObservationSource> observationSources,
                                Instant firstObserved, Instant lastObserved) {
    public CompoundCandidate {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(namespace, "namespace");
        Objects.requireNonNull(tenancyId, "tenancyId");
        components = List.copyOf(components);
        Objects.requireNonNull(mode, "mode");
        Objects.requireNonNull(scores, "scores");
        Objects.requireNonNull(state, "state");
        observationSources = observationSources == null
            ? Set.of() : Set.copyOf(observationSources);
    }
}
