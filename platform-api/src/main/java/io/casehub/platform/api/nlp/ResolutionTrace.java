package io.casehub.platform.api.nlp;

import java.util.Map;
import java.util.Objects;

public record ResolutionTrace(String action, String namespace,
                              Map<String, String> fields, String outcome) {
    public ResolutionTrace {
        Objects.requireNonNull(action, "action");
        Objects.requireNonNull(namespace, "namespace");
        fields = fields == null ? Map.of() : Map.copyOf(fields);
    }
}
