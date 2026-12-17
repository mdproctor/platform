package io.casehub.platform.nlp.intent;

import java.time.Instant;

public record CandidateScores(
    int frequency,
    Instant lastObserved,
    double decayedFrequency,
    double complexity,
    double parameterCompatibility,
    Double coherence,
    Double distinctiveness,
    Double confirmationRate,
    Double corpusNpmi,
    double compositeScore) {

    public static CandidateScores initial(int componentCount, Instant now) {
        double complexity = 1.0 / componentCount;
        return new CandidateScores(1, now, 1.0, complexity, 1.0,
            null, null, null, null, 0.0);
    }
}
