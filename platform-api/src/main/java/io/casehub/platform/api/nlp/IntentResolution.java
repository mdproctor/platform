package io.casehub.platform.api.nlp;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Four-valued intent resolution result. Exhaustive pattern matching makes missing a case
 * a compile error.
 *
 * <p>The four states map to epistemic logic:
 * <ul>
 *   <li>{@link Resolved} — Known: execute, with confidence band determining autonomy
 *   <li>{@link Ambiguous} — Known but underdetermined: present candidates for disambiguation
 *   <li>{@link Unresolved} — Unknown: escalate to next tier
 *   <li>{@link OutOfScope} — Unknowable: stop trying, respond conversationally
 * </ul>
 */
public sealed interface IntentResolution {

    record Resolved(AtomicIntent intent, ConfidenceScore confidence,
                    Map<String, String> extractedFields, int patternIndex) implements IntentResolution {

        public Resolved {
            Objects.requireNonNull(intent, "intent");
            Objects.requireNonNull(confidence, "confidence");
            extractedFields = extractedFields == null ? Map.of() : Map.copyOf(extractedFields);
        }

        public Resolved(AtomicIntent intent, ConfidenceScore confidence,
                        Map<String, String> extractedFields) {
            this(intent, confidence, extractedFields, -1);
        }
    }

    // Logically a subtype of Resolved — the system knows the candidates (Known).
    // Exists as a separate permit for computational efficiency: one exhaustive
    // pattern match at the call site vs a nested size check inside Resolved.
    record Ambiguous(List<Resolved> candidates) implements IntentResolution {

        public Ambiguous {
            Objects.requireNonNull(candidates, "candidates");
            if (candidates.size() < 2)
                throw new IllegalArgumentException("Ambiguous requires at least 2 candidates");
            candidates = List.copyOf(candidates);
        }
    }

    record Unresolved(String originalText) implements IntentResolution {

        public Unresolved {
            Objects.requireNonNull(originalText, "originalText");
        }
    }

    record OutOfScope(String originalText, String reason) implements IntentResolution {

        public OutOfScope {
            Objects.requireNonNull(originalText, "originalText");
            Objects.requireNonNull(reason, "reason");
        }
    }
}
