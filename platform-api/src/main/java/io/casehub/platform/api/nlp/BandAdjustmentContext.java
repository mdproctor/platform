package io.casehub.platform.api.nlp;

import java.util.Objects;

public record BandAdjustmentContext(
    String principalId,
    String intentName,
    String namespace,
    int patternIndex
) {
    public BandAdjustmentContext {
        Objects.requireNonNull(principalId, "principalId");
        Objects.requireNonNull(intentName, "intentName");
        Objects.requireNonNull(namespace, "namespace");
    }

    public BandAdjustmentContext(String principalId, String intentName, String namespace) {
        this(principalId, intentName, namespace, -1);
    }
}
