package io.casehub.platform.nlp.intent;

import io.casehub.platform.api.nlp.CompositionMode;

import java.util.List;
import java.util.Optional;

public interface CompositionGraphStore {

    String recordObservation(String namespace, String tenancyId,
                             List<ComponentRef> components, CompositionMode mode,
                             ObservationSource source);

    String recordCorpusObservation(String namespace, String tenancyId,
                                   List<ComponentRef> components, CompositionMode mode,
                                   ObservationSource source);


    Optional<CompoundCandidate> findCandidate(String id);

    List<CompoundCandidate> findByNamespace(String namespace, String tenancyId,
                                            CandidateState state, int limit);

    List<CompoundCandidate> findByComponent(String intentName, String namespace,
                                            String tenancyId);

    void updateScores(String id, CandidateScores scores);

    void updateState(String id, CandidateState state);

    CompoundCandidateStats stats(String namespace, String tenancyId);
}
