package io.casehub.platform.nlp.intent;

import java.time.Instant;
import java.util.Objects;

public record ResolutionEvent(String id, String namespace, String tenancyId,
                               String principalId, String text,
                               ResolutionOutcome outcome, String intentName,
                               Instant timestamp) {
    public ResolutionEvent {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(namespace, "namespace");
        Objects.requireNonNull(tenancyId, "tenancyId");
        Objects.requireNonNull(principalId, "principalId");
        Objects.requireNonNull(text, "text");
        Objects.requireNonNull(outcome, "outcome");
        Objects.requireNonNull(timestamp, "timestamp");
    }
}
