package io.casehub.platform.nlp.intent;

import java.time.Duration;
import java.time.Instant;
import java.util.*;

public class DecayScheduler {

    private static final double DEFAULT_DECAY_LAMBDA = Math.log(2) / 30.0;
    private static final Set<CandidateState> NON_TERMINAL = EnumSet.of(
        CandidateState.ACTIVE, CandidateState.EVALUATING, CandidateState.PROMOTABLE);

    private final CompositionGraphStore store;
    private final double archivalThreshold;
    private final int maxCandidates;

    public DecayScheduler(CompositionGraphStore store, double archivalThreshold,
                           int maxCandidates) {
        this.store = Objects.requireNonNull(store);
        this.archivalThreshold = archivalThreshold;
        this.maxCandidates = maxCandidates;
    }

    public void runDecay(String namespace, String tenancyId) {
        Instant now = Instant.now();
        List<CompoundCandidate> allNonTerminal = new ArrayList<>();

        for (var state : NON_TERMINAL) {
            var candidates = store.findByNamespace(namespace, tenancyId, state, Integer.MAX_VALUE);
            for (var candidate : candidates) {
                CandidateScores old = candidate.scores();
                double ageDays = Math.max(0, Duration.between(candidate.firstObserved(), now).toSeconds() / 86400.0);
                double decayedFreq = old.frequency() * Math.exp(-DEFAULT_DECAY_LAMBDA * ageDays);
                double totalMechWeight = 0.30 + 0.10 + 0.15;
                double mechanical = (0.30 * Math.min(decayedFreq / 100.0, 1.0))
                    + (0.10 * old.complexity())
                    + (0.15 * old.parameterCompatibility());
                double composite;
                if (old.coherence() != null && old.distinctiveness() != null) {
                    composite = mechanical + 0.25 * old.coherence() + 0.20 * old.distinctiveness();
                } else {
                    composite = mechanical / totalMechWeight;
                }
                CandidateScores updated = new CandidateScores(
                    old.frequency(), old.lastObserved(), decayedFreq, old.complexity(),
                    old.parameterCompatibility(), old.coherence(), old.distinctiveness(),
                    old.confirmationRate(), old.corpusNpmi(), composite);
                store.updateScores(candidate.id(), updated);
                if (composite < archivalThreshold) {
                    store.updateState(candidate.id(), CandidateState.ARCHIVED);
                } else {
                    allNonTerminal.add(candidate);
                }
            }
        }

        if (allNonTerminal.size() > maxCandidates) {
            allNonTerminal.sort(Comparator.comparingDouble(c -> c.scores().compositeScore()));
            int toArchive = allNonTerminal.size() - maxCandidates;
            for (int i = 0; i < toArchive; i++) {
                store.updateState(allNonTerminal.get(i).id(), CandidateState.ARCHIVED);
            }
        }
    }
}
