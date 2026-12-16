package io.casehub.rule.language;

import io.casehub.rule.language.api.*;
import io.casehub.rule.language.api.tree.*;
import io.casehub.rule.language.api.ActionMode;

import java.util.List;

public final class RuleParser {

    private final ModelDescriptor descriptor;
    private final ClauseChecker checker;
    private final DefinitionRegistry definitionRegistry = new DefinitionRegistry();

    public RuleParser(ModelDescriptor descriptor) {
        this.descriptor = descriptor;
        this.checker = ClauseChecker.forModel(descriptor);
    }

    public DefinitionRegistry definitionRegistry() { return definitionRegistry; }

    public RuleParseResult parseRule(String ruleText) {
        var structural = OutlineParser.parseStructure(ruleText);

        if (!structural.diagnostics().isEmpty()) {
            return new RuleParseResult.Rejected(structural.diagnostics());
        }

        if (!(structural.tree() instanceof StructuralTree.Rule rule)) {
            return new RuleParseResult.Rejected(List.of(
                    new RuleDiagnostic(RuleDiagnosticReason.UNKNOWN_KEYWORD, 0,
                            "Expected a Rule, got " + (structural.tree() == null ? "null" : structural.tree().getClass().getSimpleName()))));
        }

        if (rule.when() == null) {
            return new RuleParseResult.Rejected(List.of(
                    new RuleDiagnostic(RuleDiagnosticReason.MISSING_WHEN, 0, "No When clause")));
        }

        var walker = new ScopeWalker(checker, descriptor);
        var conditions = walker.walk(rule.when());

        var walkerDiags = walker.diagnostics();
        if (!walkerDiags.isEmpty()) {
            return new RuleParseResult.Rejected(walkerDiags);
        }

        List<ActionResolution> actions = List.of();

        var tree = new RuleTree(rule.name(), conditions, actions, ActionMode.COMPILED, ruleText);
        var validation = io.casehub.rule.language.verification.RuleValidation.validate(conditions, descriptor);
        if (!validation.passed()) {
            var diags = validation.errors().stream()
                    .map(f -> new RuleDiagnostic(RuleDiagnosticReason.CONSTRAINT_VIOLATION, 0, f.message()))
                    .toList();
            return new RuleParseResult.Rejected(diags);
        }
        return new RuleParseResult.Accepted(tree, validation);
    }

    public DefinitionParseResult parseDefinition(String definitionText) {
        var structural = OutlineParser.parseStructure(definitionText);

        if (!structural.diagnostics().isEmpty()) {
            return new DefinitionParseResult.Rejected(structural.diagnostics());
        }

        if (!(structural.tree() instanceof StructuralTree.Definition def)) {
            return new DefinitionParseResult.Rejected(List.of(
                    new RuleDiagnostic(RuleDiagnosticReason.UNKNOWN_KEYWORD, 0,
                            "Expected a Definition")));
        }

        var typeName = def.typeName();
        var typeDesc = descriptor.type(capitalize(typeName));
        if (typeDesc == null) {
            typeDesc = descriptor.typeByWord(typeName);
        }

        TypeId subjectType;
        if (typeDesc != null) {
            subjectType = new TypeId(descriptor.name(), typeDesc.name());
        } else {
            subjectType = new TypeId(descriptor.name(), capitalize(typeName));
        }

        ConditionGroup conditions;
        if (def.conditions() != null) {
            var walker = new ScopeWalker(checker, descriptor);
            conditions = walker.walk(def.conditions());
            var diags = walker.diagnostics();
            if (!diags.isEmpty()) {
                return new DefinitionParseResult.Rejected(diags);
            }
        } else {
            conditions = new ConditionGroup(GroupKind.All.INSTANCE, List.of());
        }

        var defId = new DefinitionId(def.adjective() + "-" + typeName);
        var tree = new DefinitionTree(defId, def.adjective(), subjectType,
                conditions, definitionText);

        var validation = io.casehub.rule.language.verification.RuleValidation.validate(conditions, descriptor);
        if (!validation.passed()) {
            var diags = validation.errors().stream()
                    .map(f -> new RuleDiagnostic(RuleDiagnosticReason.CONSTRAINT_VIOLATION, 0, f.message()))
                    .toList();
            return new DefinitionParseResult.Rejected(diags);
        }
        definitionRegistry.register(tree);
        return new DefinitionParseResult.Accepted(tree, validation);
    }

    private static String capitalize(String s) {
        if (s == null || s.isEmpty()) return s;
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }
}
