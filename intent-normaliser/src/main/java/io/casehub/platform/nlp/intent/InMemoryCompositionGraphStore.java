package io.casehub.platform.nlp.intent;

import io.casehub.platform.api.nlp.CompositionMode;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

public class InMemoryCompositionGraphStore implements CompositionGraphStore {

    private final ConcurrentHashMap<String, CompoundCandidate> candidates = new ConcurrentHashMap<>();

    @Override
    public String recordObservation(String namespace, String tenancyId,
                                     List<ComponentRef> components, CompositionMode mode,
                                     ObservationSource source) {
        String id = computeId(namespace, tenancyId, components, mode);
        Instant now = Instant.now();
        candidates.compute(id, (key, existing) -> {
            if (existing == null) {
                return new CompoundCandidate(id, namespace, tenancyId, components, mode,
                    CandidateScores.initial(components.size(), now),
                    CandidateState.ACTIVE, 0,
                    Set.of(source), now, now);
            }
            CandidateScores updated = new CandidateScores(
                existing.scores().frequency() + 1, now,
                existing.scores().decayedFrequency(),
                existing.scores().complexity(),
                existing.scores().parameterCompatibility(),
                existing.scores().coherence(),
                existing.scores().distinctiveness(),
                existing.scores().confirmationRate(),
                existing.scores().corpusNpmi(),
                existing.scores().compositeScore());
            var sources = new java.util.HashSet<>(existing.observationSources());
            sources.add(source);
            return new CompoundCandidate(id, namespace, tenancyId, components, mode,
                updated, existing.state(), existing.evaluationAttempts(),
                Set.copyOf(sources), existing.firstObserved(), now);
        });
        return id;
    }

    @Override
    public String recordCorpusObservation(String namespace, String tenancyId,
                                          List<ComponentRef> components, CompositionMode mode,
                                          ObservationSource source) {
        String  id  = computeId(namespace, tenancyId, components, mode);
        Instant now = Instant.now();
        candidates.compute(id, (key, existing) -> {
            if (existing == null) {
                CandidateScores scores = new CandidateScores(0, now, 0.0,
                                                             1.0 / components.size(), 1.0, null, null, null, null, 0.0);
                return new CompoundCandidate(id, namespace, tenancyId, components, mode,
                                             scores, CandidateState.ACTIVE, 0,
                                             Set.of(source), now, now);
            }
            var sources = new java.util.HashSet<>(existing.observationSources());
            sources.add(source);
            return new CompoundCandidate(id, namespace, tenancyId, components, mode,
                                         existing.scores(), existing.state(), existing.evaluationAttempts(),
                                         Set.copyOf(sources), existing.firstObserved(), now);
        });
        return id;
    }


    @Override
    public Optional<CompoundCandidate> findCandidate(String id) {
        return Optional.ofNullable(candidates.get(id));
    }

    @Override
    public List<CompoundCandidate> findByNamespace(String namespace, String tenancyId,
                                                    CandidateState state, int limit) {
        return candidates.values().stream()
            .filter(c -> c.namespace().equals(namespace))
            .filter(c -> c.tenancyId().equals(tenancyId))
            .filter(c -> c.state() == state)
            .limit(limit)
            .toList();
    }

    @Override
    public List<CompoundCandidate> findByComponent(String intentName, String namespace,
                                                    String tenancyId) {
        return candidates.values().stream()
            .filter(c -> c.namespace().equals(namespace))
            .filter(c -> c.tenancyId().equals(tenancyId))
            .filter(c -> c.components().stream()
                .anyMatch(comp -> comp.intentName().equals(intentName)))
            .toList();
    }

    @Override
    public void updateScores(String id, CandidateScores scores) {
        candidates.computeIfPresent(id, (key, existing) ->
            new CompoundCandidate(id, existing.namespace(), existing.tenancyId(),
                existing.components(), existing.mode(), scores, existing.state(),
                existing.evaluationAttempts(), existing.observationSources(),
                existing.firstObserved(), existing.lastObserved()));
    }

    @Override
    public void updateState(String id, CandidateState state) {
        candidates.computeIfPresent(id, (key, existing) ->
            new CompoundCandidate(id, existing.namespace(), existing.tenancyId(),
                existing.components(), existing.mode(), existing.scores(), state,
                existing.evaluationAttempts(), existing.observationSources(),
                existing.firstObserved(), existing.lastObserved()));
    }

    @Override
    public CompoundCandidateStats stats(String namespace, String tenancyId) {
        var filtered = candidates.values().stream()
            .filter(c -> c.namespace().equals(namespace))
            .filter(c -> c.tenancyId().equals(tenancyId))
            .toList();

        int active = 0, promotable = 0, promoted = 0, archived = 0;
        Map<String, Integer> componentFreq = new HashMap<>();
        for (var c : filtered) {
            switch (c.state()) {
                case ACTIVE, EVALUATING -> active++;
                case PROMOTABLE -> promotable++;
                case PROMOTED -> promoted++;
                case ARCHIVED -> archived++;
                default -> {}
            }
            for (var comp : c.components()) {
                componentFreq.merge(comp.intentName(), 1, Integer::sum);
            }
        }
        return new CompoundCandidateStats(filtered.size(), active, promotable,
            promoted, archived, componentFreq);
    }

    static String computeId(String namespace, String tenancyId,
                              List<ComponentRef> components, CompositionMode mode) {
        var names = components.stream().map(ComponentRef::intentName);
        if (mode == CompositionMode.UNORDERED) names = names.sorted();
        String raw = namespace + "|" + tenancyId + "|" + mode + "|" +
            names.collect(Collectors.joining(","));
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                .digest(raw.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash, 0, 16);
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError("SHA-256 not available", e);
        }
    }
}
