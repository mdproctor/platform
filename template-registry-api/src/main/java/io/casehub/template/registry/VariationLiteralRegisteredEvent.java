package io.casehub.template.registry;

import java.util.Objects;

public record VariationLiteralRegisteredEvent(
        String namespace,
        String intentName,
        String pattern
) {
    public VariationLiteralRegisteredEvent {
        Objects.requireNonNull(namespace, "namespace");
        Objects.requireNonNull(intentName, "intentName");
        Objects.requireNonNull(pattern, "pattern");
    }
}
