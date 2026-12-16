package io.casehub.rule.language;

import io.casehub.rule.language.api.tree.ActionArg;
import io.casehub.rule.language.api.tree.ActionResolution;
import io.casehub.rule.language.api.tree.BindingId;
import io.casehub.rule.language.api.tree.ConditionGroup;
import io.casehub.rule.language.api.tree.ConditionItem;
import io.casehub.rule.language.api.tree.RuleTree;
import io.casehub.rule.language.api.tree.Thing;

import java.util.LinkedHashSet;
import java.util.Set;

public final class FiringAnalysis {

    private FiringAnalysis() {}

    public static FiringResult of(RuleTree rule) {
        var allBindings = new LinkedHashSet<BindingId>();
        collectBindings(rule.conditions(), allBindings);

        var forEachSet = new LinkedHashSet<BindingId>();

        for (var ar : rule.actions()) {
            switch (ar) {
                case ActionResolution.Compiled c -> {
                    for (var arg : c.action().args().values()) {
                        if (arg instanceof ActionArg.ThingRef ref && ref.thing() instanceof Thing.Bound b) {
                            forEachSet.add(b.binding());
                        }
                    }
                }
                case ActionResolution.McpNormalised m -> {
                    for (var value : m.parameterTemplate().values()) {
                        if (value.startsWith("$")) {
                            String indexStr = value.contains(".")
                                    ? value.substring(1, value.indexOf('.'))
                                    : value.substring(1);
                            try {
                                forEachSet.add(new BindingId(Integer.parseInt(indexStr)));
                            } catch (NumberFormatException ignored) {}
                        }
                    }
                }
            }
        }

        if (forEachSet.isEmpty() && !allBindings.isEmpty()) {
            forEachSet.add(allBindings.iterator().next());
        }

        var existentials = new LinkedHashSet<>(allBindings);
        existentials.removeAll(forEachSet);

        return new FiringResult(allBindings, forEachSet, existentials);
    }

    private static void collectBindings(ConditionGroup group, Set<BindingId> bindings) {
        for (var item : group.items()) {
            switch (item) {
                case ConditionItem.Intro intro -> bindings.add(intro.introduction().id());
                case ConditionItem.Nested nested -> collectBindings(nested.group(), bindings);
                case ConditionItem.Line ignored -> {}
                case ConditionItem.Sequence ignored -> {}
            }
        }
    }

    public record FiringResult(
            Set<BindingId> allBindings,
            Set<BindingId> forEachBindings,
            Set<BindingId> existentialBindings
    ) {
        public boolean isForEach(BindingId id) { return forEachBindings.contains(id); }
        public boolean isExistential(BindingId id) { return existentialBindings.contains(id); }
    }
}
