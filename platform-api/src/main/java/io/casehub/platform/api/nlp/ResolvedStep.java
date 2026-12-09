package io.casehub.platform.api.nlp;

import java.util.Map;
import java.util.Objects;

public record ResolvedStep(AtomicIntent intent, String originalText,
                           Map<String, String> extractedFields) {
    public ResolvedStep {
        Objects.requireNonNull(intent, "intent");
        Objects.requireNonNull(originalText, "originalText");
        extractedFields = extractedFields == null ? Map.of() : Map.copyOf(extractedFields);
    }
}
