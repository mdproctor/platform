package io.casehub.platform.nlp.intent;

import io.casehub.platform.api.nlp.CompositionMode;

import java.util.List;
import java.util.Map;
import java.util.Optional;

public class NoOpCompositionGraphStore implements CompositionGraphStore {

    @Override
    public String recordObservation(String namespace, String tenancyId,
                                     List<ComponentRef> components, CompositionMode mode,
                                     ObservationSource source) {
        return "noop";
    }

    @Override
    public String recordCorpusObservation(String namespace, String tenancyId,
                                          List<ComponentRef> components, CompositionMode mode,
                                          ObservationSource source) {
        return "noop";
    }


    @Override
    public Optional<CompoundCandidate> findCandidate(String id) {
        return Optional.empty();
    }

    @Override
    public List<CompoundCandidate> findByNamespace(String namespace, String tenancyId,
                                                    CandidateState state, int limit) {
        return List.of();
    }

    @Override
    public List<CompoundCandidate> findByComponent(String intentName, String namespace,
                                                    String tenancyId) {
        return List.of();
    }

    @Override
    public void updateScores(String id, CandidateScores scores) {}

    @Override
    public void updateState(String id, CandidateState state) {}

    @Override
    public CompoundCandidateStats stats(String namespace, String tenancyId) {
        return new CompoundCandidateStats(0, 0, 0, 0, 0, Map.of());
    }
}
