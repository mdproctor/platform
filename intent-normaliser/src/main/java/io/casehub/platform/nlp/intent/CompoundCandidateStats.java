package io.casehub.platform.nlp.intent;

import java.util.Map;

public record CompoundCandidateStats(
    int totalCandidates, int activeCandidates, int promotableCandidates,
    int promotedCount, int archivedCount,
    Map<String, Integer> componentFrequency) {

    public CompoundCandidateStats {
        componentFrequency = Map.copyOf(componentFrequency);
    }
}
