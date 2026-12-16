package io.casehub.rule.language.api.tree;

import io.casehub.rule.language.api.ActionMode;

import java.util.List;

public record RuleTree(String name, ConditionGroup conditions,
                       List<ActionResolution> actions, ActionMode actionMode,
                       String sourceText) {
    public RuleTree { actions = List.copyOf(actions); }
}
