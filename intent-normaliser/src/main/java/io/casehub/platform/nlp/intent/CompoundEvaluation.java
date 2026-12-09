package io.casehub.platform.nlp.intent;

import java.util.List;

public record CompoundEvaluation(double coherence, double distinctiveness,
                                  String suggestedName, List<String> suggestedBoundary) {
    public CompoundEvaluation {
        suggestedBoundary = suggestedBoundary == null ? List.of() : List.copyOf(suggestedBoundary);
    }
}
