package io.casehub.template.registry;

import java.util.Map;
import java.util.Objects;

public record VariationConfirmedEvent(
    String namespace,
    String templateName,
    int patternIndex,
    String originalText,
    Map<String, String> extractedFields
) {
    public VariationConfirmedEvent {
        Objects.requireNonNull(namespace, "namespace");
        Objects.requireNonNull(templateName, "templateName");
        Objects.requireNonNull(originalText, "originalText");
        extractedFields = extractedFields != null ? Map.copyOf(extractedFields) : Map.of();
    }
}
