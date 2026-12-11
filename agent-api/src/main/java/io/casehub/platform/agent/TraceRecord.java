package io.casehub.platform.agent;

import java.util.Map;
import java.util.Objects;

public record TraceRecord(String intentName, String namespace,
                          Map<String, String> parameters, String resultSummary) {
    public TraceRecord {
        Objects.requireNonNull(intentName, "intentName");
        Objects.requireNonNull(namespace, "namespace");
        parameters = parameters == null ? Map.of() : Map.copyOf(parameters);
    }

    public String toCompactForm() {
        return "[reflex: " + intentName + " → " + resultSummary + "]";
    }
}
