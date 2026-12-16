package io.casehub.rule.language;

import io.casehub.rule.language.api.ActionMode;

import java.util.List;

public sealed interface StructuralTree {

    record Rule(String name, StructuralGroup when, List<String> thenLines,
                ActionMode actionMode) implements StructuralTree {}

    record Definition(String name, String adjective, String typeName,
                      StructuralGroup conditions) implements StructuralTree {}

    record StructuralGroup(String keyword, List<StructuralItem> items) {
        public StructuralGroup {items = List.copyOf(items);}
    }

    sealed interface StructuralItem {
        record Line(String text, int lineNumber) implements StructuralItem {}

        record Group(StructuralGroup group) implements StructuralItem {}

        record Sequence(List<SequenceStep> steps, String within,
                        String noEventBetween, String forTheSame,
                        int lineNumber) implements StructuralItem {
            public Sequence {steps = List.copyOf(steps);}
        }
    }

    sealed interface SequenceStep {
        record EventLine(String text, int lineNumber) implements SequenceStep {}

        record EventGroup(String keyword, List<SequenceStep> members) implements SequenceStep {}

        record NestedSequence(List<SequenceStep> steps, String within,
                              String noEventBetween, String forTheSame,
                              int lineNumber) implements SequenceStep {}

        record Repetition(String repeatSpec, String eventText, int lineNumber) implements SequenceStep {}

        record AbsenceTimeout(String eventName, String duration, int lineNumber) implements SequenceStep {}
    }

    record StructuralParseResult(StructuralTree tree, List<RuleDiagnostic> diagnostics) {
        public boolean isOk() {return tree != null && diagnostics.isEmpty();}

        public String name() {
            return switch (tree) {
                case Rule r -> r.name();
                case Definition d -> d.name();
                case null -> null;
            };
        }

        public List<StructuralItem> whenItems() {
            return switch (tree) {
                case Rule r -> r.when() != null ? r.when().items() : List.of();
                case Definition d -> d.conditions() != null ? d.conditions().items() : List.of();
                case null -> List.of();
            };
        }
    }
}
