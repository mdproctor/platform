package io.casehub.rule.language.boundary;

import io.casehub.rule.language.api.ActionMode;
import io.casehub.rule.language.api.tree.ConditionGroup;
import io.casehub.rule.language.api.tree.ConditionItem;
import io.casehub.rule.language.api.tree.GroupKind;
import io.casehub.rule.language.api.tree.RuleTree;
import io.casehub.rule.language.evaluation.RuleEvaluator;

import java.util.ArrayList;
import java.util.List;

public final class RuleLints {

    private RuleLints() {}

    public static List<LintWarning> check(RuleTree rule, BoundaryExampleSet examples,
                                          RuleEvaluator evaluator) {
        var warnings = new ArrayList<LintWarning>();
        checkNeverFires(examples, warnings);
        checkDeadAlternative(rule, examples, evaluator, warnings);
        checkRedundantCondition(rule, examples, evaluator, warnings);
        return warnings;
    }

    private static void checkNeverFires(BoundaryExampleSet examples, List<LintWarning> out) {
        if (examples.typicalCase() != null &&
                examples.typicalCase().description().contains("could not")) {
            out.add(new LintWarning(LintKind.NEVER_FIRES, "No satisfiable world found"));
        }
    }

    private static void checkDeadAlternative(RuleTree rule, BoundaryExampleSet examples,
                                              RuleEvaluator evaluator, List<LintWarning> out) {
        if (!(rule.conditions().kind() instanceof GroupKind.Any)) return;
        var items = rule.conditions().items();
        for (int i = 0; i < items.size(); i++) {
            var item = items.get(i);
            if (item instanceof ConditionItem.Intro) continue;
            final int branchIdx = i;
            boolean neverDecides = !examples.rows().isEmpty() && examples.rows().stream().allMatch(row -> {
                var reduced = withoutItem(rule, branchIdx);
                if (evaluator.evaluate(rule, row.firingWorld()).fires() !=
                        evaluator.evaluate(reduced, row.firingWorld()).fires()) return false;
                return evaluator.evaluate(rule, row.nonFiringWorld()).fires() ==
                        evaluator.evaluate(reduced, row.nonFiringWorld()).fires();
            });
            if (neverDecides) {
                out.add(new LintWarning(LintKind.DEAD_ALTERNATIVE, "Branch " + (i + 1) + " never decides the outcome"));
            }
        }
    }

    private static void checkRedundantCondition(RuleTree rule, BoundaryExampleSet examples,
                                                 RuleEvaluator evaluator, List<LintWarning> out) {
        var generator = new MutantGenerator();
        var mutants = generator.generate(rule);
        var dropMutants = mutants.stream().filter(m -> m.label().startsWith("drop-condition")).toList();

        for (var mutant : dropMutants) {
            // Skip if the mutant produces an empty condition group — it trivially fires for any world
            long nonIntroItems = mutant.mutatedTree().conditions().items().stream()
                    .filter(i -> !(i instanceof ConditionItem.Intro)).count();
            if (nonIntroItems == 0) continue;

            boolean killed = !examples.rows().isEmpty() && examples.rows().stream().anyMatch(row -> {
                var originalFires = evaluator.evaluate(rule, row.firingWorld()).fires();
                var mutatedFires = evaluator.evaluate(mutant.mutatedTree(), row.firingWorld()).fires();
                if (originalFires != mutatedFires) return true;
                var originalNonFires = evaluator.evaluate(rule, row.nonFiringWorld()).fires();
                var mutatedNonFires = evaluator.evaluate(mutant.mutatedTree(), row.nonFiringWorld()).fires();
                return originalNonFires != mutatedNonFires;
            });
            if (!killed && !examples.rows().isEmpty()) {
                out.add(new LintWarning(LintKind.REDUNDANT_CONDITION,
                        "Condition in " + mutant.label() + " appears redundant"));
            }
        }
    }

    private static RuleTree withoutItem(RuleTree rule, int index) {
        var items = new ArrayList<>(rule.conditions().items());
        items.remove(index);
        var group = new ConditionGroup(rule.conditions().kind(), items);
        return new RuleTree(rule.name(), group, rule.actions(), rule.actionMode(), rule.sourceText());
    }
}
