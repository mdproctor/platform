package io.casehub.platform.nlp.intent;

import io.casehub.platform.api.nlp.CompositionMode;
import io.casehub.platform.api.nlp.IntentResolution;
import io.casehub.platform.api.nlp.ToolMapping;

import java.util.List;
import java.util.Objects;

public sealed interface ReflexDecision {

    record Execute(IntentResolution.Resolved resolved,
                   ToolMapping toolMapping) implements ReflexDecision {
        public Execute {
            Objects.requireNonNull(resolved, "resolved");
            Objects.requireNonNull(toolMapping, "toolMapping");
        }
    }

    record Confirm(IntentResolution.Resolved resolved) implements ReflexDecision {
        public Confirm {
            Objects.requireNonNull(resolved, "resolved");
        }
    }

    record Ambiguous(List<IntentResolution.Resolved> candidates) implements ReflexDecision {
        public Ambiguous {
            Objects.requireNonNull(candidates, "candidates");
            if (candidates.size() < 2)
                throw new IllegalArgumentException("Ambiguous requires at least 2 candidates");
            candidates = List.copyOf(candidates);
        }
    }


    record ClauseDecision(String clauseText, ReflexDecision decision) {
        public ClauseDecision {
            Objects.requireNonNull(clauseText, "clauseText");
            Objects.requireNonNull(decision, "decision");
        }
    }


    record ComposedExecute(List<ClauseDecision> clauses,
                           CompositionMode mode) implements ReflexDecision {
        public ComposedExecute {
            Objects.requireNonNull(clauses, "clauses");
            if (clauses.size() < 2) {throw new IllegalArgumentException("ComposedExecute requires at least 2 clauses");}
            clauses = List.copyOf(clauses);
            Objects.requireNonNull(mode, "mode");
        }
    }

    record Fallthrough() implements ReflexDecision {}
}
