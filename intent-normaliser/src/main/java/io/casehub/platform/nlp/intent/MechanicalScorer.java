package io.casehub.platform.nlp.intent;

import io.casehub.platform.api.nlp.AtomicIntent;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

public class MechanicalScorer {

    private static final double DEFAULT_DECAY_LAMBDA = Math.log(2) / 30.0;
    private static final double W_DECAYED_FREQ = 0.25;
    private static final double W_COMPLEXITY = 0.10;
    private static final double W_PARAM_COMPAT = 0.10;
    private static final double W_CORPUS_NPMI = 0.15;

    private final CompositionGraphStore store;

    public MechanicalScorer(CompositionGraphStore store) {
        this.store = Objects.requireNonNull(store, "store");
    }

    public void updateScores(String candidateId, List<AtomicIntent> componentIntents) {
        store.findCandidate(candidateId).ifPresent(candidate -> {
            CandidateScores old = candidate.scores();
            Instant now = Instant.now();
            double ageDays = Math.max(0, Duration.between(candidate.firstObserved(), now).toSeconds() / 86400.0);
            double decayedFreq = old.frequency() * Math.exp(-DEFAULT_DECAY_LAMBDA * ageDays);
            double complexity = 1.0 / candidate.components().size();
            double paramCompat = computeParameterCompatibility(componentIntents);
            double totalWeight = W_DECAYED_FREQ + W_COMPLEXITY + W_PARAM_COMPAT;
            double weighted = (W_DECAYED_FREQ * normalise(decayedFreq, 100))
                + (W_COMPLEXITY * complexity)
                + (W_PARAM_COMPAT * paramCompat);
            if (old.coherence() != null) {
                weighted += 0.20 * old.coherence();
                totalWeight += 0.20;
            }
            if (old.distinctiveness() != null) {
                weighted += 0.15 * old.distinctiveness();
                totalWeight += 0.15;
            }
            if (old.corpusNpmi() != null) {
                weighted += W_CORPUS_NPMI * Math.max(0, old.corpusNpmi());
                totalWeight += W_CORPUS_NPMI;
            }
            double composite = weighted / totalWeight;
            CandidateScores updated = new CandidateScores(
                old.frequency(), now, decayedFreq, complexity, paramCompat,
                old.coherence(), old.distinctiveness(), old.confirmationRate(),
                old.corpusNpmi(), composite);
            store.updateScores(candidateId, updated);
        });
    }

    static double computeParameterCompatibility(List<AtomicIntent> intents) {
        if (intents.size() < 2) return 1.0;
        Set<String> seen = new HashSet<>();
        int overlaps = 0;
        int total = 0;
        for (var intent : intents) {
            for (String param : intent.parameters()) {
                total++;
                if (!seen.add(param)) overlaps++;
            }
        }
        if (total == 0) return 1.0;
        return 1.0 - ((double) overlaps / total);
    }

    private static double normalise(double value, double scale) {
        return Math.min(value / scale, 1.0);
    }
}
