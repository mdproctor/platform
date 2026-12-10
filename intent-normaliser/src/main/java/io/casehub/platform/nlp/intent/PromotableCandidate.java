package io.casehub.platform.nlp.intent;

import java.util.List;

public record PromotableCandidate(String candidateId, String namespace,
                                   List<String> componentNames, double compositeScore,
                                   Double coherence, String suggestedName) {}
