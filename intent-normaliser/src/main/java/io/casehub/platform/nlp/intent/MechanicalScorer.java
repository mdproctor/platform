package io.casehub.platform.nlp.intent;

import io.casehub.platform.api.nlp.AtomicIntent;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

public class MechanicalScorer {

    private static final double DEFAULT_DECAY_LAMBDA = Math.log(2) / 30.0;
    private static final double W_DECAYED_FREQ = 0.30;
    private static final double W_COMPLEXITY = 0.10;
    private static final double W_PARAM_COMPAT = 0.15;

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
            double totalMechWeight = W_DECAYED_FREQ + W_COMPLEXITY + W_PARAM_COMPAT;
            double mechanical = (W_DECAYED_FREQ * normalise(decayedFreq, 100))
                + (W_COMPLEXITY * complexity)
                + (W_PARAM_COMPAT * paramCompat);
            double composite;
            if (old.coherence() != null && old.distinctiveness() != null) {
                composite = mechanical + 0.25 * old.coherence() + 0.20 * old.distinctiveness();
            } else {
                composite = mechanical / totalMechWeight;
            }
            CandidateScores updated = new CandidateScores(
                old.frequency(), now, decayedFreq, complexity, paramCompat,
                old.coherence(), old.distinctiveness(), old.confirmationRate(),
                composite);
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
