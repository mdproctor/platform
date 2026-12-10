package io.casehub.platform.nlp.intent;

import java.util.List;

public sealed interface PromotionResult {
    record Success(String intentName, int variationCount,
                   List<CascadeEffect> cascadeEffects) implements PromotionResult {
        public Success { cascadeEffects = List.copyOf(cascadeEffects); }
    }
    record ValidationFailed(List<String> failures) implements PromotionResult {
        public ValidationFailed { failures = List.copyOf(failures); }
    }
    record AlreadyPromoted(String intentName) implements PromotionResult {}
    record NotFound(String candidateId) implements PromotionResult {}
    record NotPromotable(String candidateId, CandidateState actualState) implements PromotionResult {}
}
