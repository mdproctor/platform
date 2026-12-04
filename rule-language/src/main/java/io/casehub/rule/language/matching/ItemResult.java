package io.casehub.rule.language.matching;

import io.casehub.rule.language.api.Diagnostic;
import io.casehub.rule.language.api.tree.Clause;

import java.util.List;

public record ItemResult(
        boolean accepted,
        List<Clause> trees,
        List<Diagnostic> diagnostics
) {
    public ItemResult {
        trees = trees == null ? List.of() : List.copyOf(trees);
        diagnostics = diagnostics == null ? List.of() : List.copyOf(diagnostics);
    }

    public static ItemResult accepted(List<Clause> trees) {
        return new ItemResult(true, trees, List.of());
    }

    public static ItemResult rejected(List<Diagnostic> diagnostics) {
        return new ItemResult(false, List.of(), diagnostics);
    }
}
