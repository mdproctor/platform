package io.casehub.platform.nlp.intent;

import java.util.List;

public record ValidationResult(boolean valid, List<String> failures) {
    public ValidationResult {
        failures = failures == null ? List.of() : List.copyOf(failures);
    }

    public static ValidationResult success() {
        return new ValidationResult(true, List.of());
    }

    public static ValidationResult failure(List<String> failures) {
        return new ValidationResult(false, failures);
    }
}
