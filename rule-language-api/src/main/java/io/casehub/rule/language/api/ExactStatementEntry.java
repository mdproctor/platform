package io.casehub.rule.language.api;

import io.casehub.rule.language.api.tree.Clause;

import java.util.List;
import java.util.Objects;

public record ExactStatementEntry(
        String canonicalKey,
        Clause tree,
        StatementKind kind,
        List<PlaceholderSlot> slots,
        String modelVersion
) {
    public ExactStatementEntry {
        Objects.requireNonNull(canonicalKey, "canonicalKey");
        Objects.requireNonNull(tree, "tree");
        Objects.requireNonNull(kind, "kind");
        slots = slots == null ? List.of() : List.copyOf(slots);
    }

    public record PlaceholderSlot(int position, String type) {
        public PlaceholderSlot {
            Objects.requireNonNull(type, "type");
        }
    }
}
