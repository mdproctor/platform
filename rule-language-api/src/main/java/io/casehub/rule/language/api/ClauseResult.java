package io.casehub.rule.language.api;

import io.casehub.rule.language.api.tree.Clause;

import java.util.List;
import java.util.Objects;

/**
 * The result of checking one line of schema-like English.
 * <p>
 * Exactly one of three outcomes:
 * <ul>
 *   <li>{@link Accepted} — one distinct reading; carries the tree and its canonical text.</li>
 *   <li>{@link Rejected} — no reading; carries a diagnostic.</li>
 *   <li>{@link Ambiguous} — two or more distinct readings; carries all of them as text.</li>
 * </ul>
 */
public sealed interface ClauseResult {

    record Accepted(Clause tree, String canonicalText, StatementKind kind) implements ClauseResult {
        public Accepted {
            Objects.requireNonNull(tree, "tree");
            Objects.requireNonNull(canonicalText, "canonicalText");
            if (kind == null) {kind = StatementKind.CONDITION;}
        }

        public Accepted(Clause tree, String canonicalText) {
            this(tree, canonicalText, StatementKind.CONDITION);
        }
    }

    /**
     * The clause was rejected: no shape matched or resolution failed.
     *
     * @param diagnostic the reason for rejection
     */
    record Rejected(Diagnostic diagnostic) implements ClauseResult {
        public Rejected {
            Objects.requireNonNull(diagnostic, "diagnostic");
        }
    }

    /**
     * The clause is ambiguous: two or more distinct trees.
     *
     * @param readings     the distinct trees (immutable)
     * @param readingTexts the canonical text of each reading (immutable)
     */
    record Ambiguous(List<Clause> readings, List<String> readingTexts) implements ClauseResult {
        public Ambiguous {
            Objects.requireNonNull(readings, "readings");
            Objects.requireNonNull(readingTexts, "readingTexts");
            readings = List.copyOf(readings);
            readingTexts = List.copyOf(readingTexts);
        }
    }
}
