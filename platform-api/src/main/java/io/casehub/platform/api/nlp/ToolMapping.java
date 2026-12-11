package io.casehub.platform.api.nlp;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public record ToolMapping(String intentName, String namespace,
                          String toolName, Map<String, String> fieldMappings) {
    public ToolMapping {
        Objects.requireNonNull(intentName, "intentName");
        Objects.requireNonNull(namespace, "namespace");
        Objects.requireNonNull(toolName, "toolName");
        fieldMappings = fieldMappings == null ? Map.of() : Map.copyOf(fieldMappings);
    }

    public Map<String, String> mapFields(Map<String, String> extractedFields) {
        if (fieldMappings.isEmpty()) return extractedFields;
        var mapped = new LinkedHashMap<String, String>();
        for (var entry : extractedFields.entrySet()) {
            String targetKey = fieldMappings.getOrDefault(entry.getKey(), entry.getKey());
            mapped.put(targetKey, entry.getValue());
        }
        return Map.copyOf(mapped);
    }
}
