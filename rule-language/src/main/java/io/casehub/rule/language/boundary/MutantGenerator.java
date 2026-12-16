package io.casehub.rule.language.boundary;

import io.casehub.rule.language.api.ActionMode;
import io.casehub.rule.language.api.tree.*;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

public final class MutantGenerator {

    public List<Mutant> generate(RuleTree rule) {
        var mutants = new ArrayList<Mutant>();
        mutateGroup(rule, rule.conditions(), mutants);
        return mutants;
    }

    private void mutateGroup(RuleTree rule, ConditionGroup group, List<Mutant> out) {
        // Drop-condition mutants: remove one non-intro item at a time
        for (int i = 0; i < group.items().size(); i++) {
            var item = group.items().get(i);
            if (!(item instanceof ConditionItem.Intro)) {
                var dropped = withoutItem(group, i);
                out.add(new Mutant("drop-condition-" + (i + 1),
                        replaceConditions(rule, dropped)));
            }
        }
        // And/or swap
        if (group.kind() instanceof GroupKind.All) {
            out.add(new Mutant("andor-swap-to-any",
                    replaceConditions(rule, new ConditionGroup(GroupKind.Any.INSTANCE, group.items()))));
        } else if (group.kind() instanceof GroupKind.Any) {
            out.add(new Mutant("andor-swap-to-all",
                    replaceConditions(rule, new ConditionGroup(GroupKind.All.INSTANCE, group.items()))));
        }
        // Recurse into clauses and nested groups
        for (int i = 0; i < group.items().size(); i++) {
            var item = group.items().get(i);
            switch (item) {
                case ConditionItem.Line l -> mutateClause(rule, group, i, l.clause(), out);
                case ConditionItem.Nested n -> mutateGroup(rule, n.group(), out);
                default -> {}
            }
        }
    }

    private void mutateClause(RuleTree rule, ConditionGroup group, int idx,
                               Clause clause, List<Mutant> out) {
        switch (clause) {
            case Clause.Compare c -> {
                if (c.right() instanceof Value.Literal lit && lit.value() instanceof BigDecimal bd) {
                    var step = BigDecimal.ONE;
                    out.add(new Mutant("threshold-shift-up-" + (idx + 1),
                            replaceConditions(rule, replaceItem(group, idx,
                                    new ConditionItem.Line(new Clause.Compare(c.left(), c.op(),
                                            new Value.Literal(bd.add(step), lit.text(), lit.unit())))))));
                    out.add(new Mutant("threshold-shift-down-" + (idx + 1),
                            replaceConditions(rule, replaceItem(group, idx,
                                    new ConditionItem.Line(new Clause.Compare(c.left(), c.op(),
                                            new Value.Literal(bd.subtract(step), lit.text(), lit.unit())))))));
                }
                var adjacent = adjacentOp(c.op());
                if (adjacent != null) {
                    out.add(new Mutant("operator-boundary-" + adjacent + "-" + (idx + 1),
                            replaceConditions(rule, replaceItem(group, idx,
                                    new ConditionItem.Line(new Clause.Compare(c.left(), adjacent, c.right()))))));
                }
            }
            case Clause.State s -> {
                out.add(new Mutant("enum-negate-" + (idx + 1),
                        replaceConditions(rule, replaceItem(group, idx,
                                new ConditionItem.Line(new Clause.State(s.thing(), s.property(), s.value(), !s.negated()))))));
            }
            case Clause.Exists e -> {
                out.add(new Mutant("exists-negate-" + (idx + 1),
                        replaceConditions(rule, replaceItem(group, idx,
                                new ConditionItem.Line(new Clause.Not(e))))));
            }
            case Clause.Not n -> {
                out.add(new Mutant("not-remove-" + (idx + 1),
                        replaceConditions(rule, replaceItem(group, idx,
                                new ConditionItem.Line(n.clause())))));
            }
            default -> {}
        }
    }

    private Op adjacentOp(Op op) {
        return switch (op) {
            case GT -> Op.GE;
            case GE -> Op.GT;
            case LT -> Op.LE;
            case LE -> Op.LT;
            default -> null;
        };
    }

    private ConditionGroup withoutItem(ConditionGroup group, int index) {
        var items = new ArrayList<>(group.items());
        items.remove(index);
        return new ConditionGroup(group.kind(), items);
    }

    private ConditionGroup replaceItem(ConditionGroup group, int index, ConditionItem item) {
        var items = new ArrayList<>(group.items());
        items.set(index, item);
        return new ConditionGroup(group.kind(), items);
    }

    private RuleTree replaceConditions(RuleTree rule, ConditionGroup group) {
        return new RuleTree(rule.name(), group, rule.actions(), rule.actionMode(), rule.sourceText());
    }
}
