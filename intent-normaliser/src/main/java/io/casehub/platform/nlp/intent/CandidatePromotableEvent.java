package io.casehub.platform.nlp.intent;

public record CandidatePromotableEvent(String candidateId, String namespace,
                                        String tenancyId, String suggestedName,
                                        double compositeScore) {}
