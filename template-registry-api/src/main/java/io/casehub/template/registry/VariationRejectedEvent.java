package io.casehub.template.registry;

import java.util.Objects;

public record VariationRejectedEvent(
    String namespace,
    String templateName,
    int patternIndex,
    String originalText
) {
    public VariationRejectedEvent {
        Objects.requireNonNull(namespace, "namespace");
        Objects.requireNonNull(templateName, "templateName");
        Objects.requireNonNull(originalText, "originalText");
    }
}
