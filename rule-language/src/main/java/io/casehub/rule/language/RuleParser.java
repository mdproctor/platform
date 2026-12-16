package io.casehub.rule.language;

import io.casehub.rule.language.api.*;
import io.casehub.rule.language.api.tree.*;

import java.util.ArrayList;
import java.util.List;

public final class RuleParser {

    private final ModelDescriptor descriptor;
    private final ClauseChecker checker;
    private final DefinitionRegistry definitionRegistry = new DefinitionRegistry();
    private final ActionRegistry actionRegistry;
    private final ActionResolver mcpResolver;
    private final boolean resolveActions;

    public RuleParser(ModelDescriptor descriptor) {
        this.descriptor = descriptor;
        this.checker = ClauseChecker.forModel(descriptor);
        this.actionRegistry = null;
        this.mcpResolver = null;
        this.resolveActions = false;
    }

    public RuleParser(ModelDescriptor descriptor, ActionRegistry actionRegistry) {
        this(descriptor, actionRegistry, null);
    }

    public RuleParser(ModelDescriptor descriptor, ActionRegistry actionRegistry,
                      ActionResolver mcpResolver) {
        this.descriptor = descriptor;
        this.checker = ClauseChecker.forModel(descriptor);
        this.actionRegistry = actionRegistry;
        this.mcpResolver = mcpResolver;
        this.resolveActions = true;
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
        if (resolveActions) {
            var actionDiags = new ArrayList<RuleDiagnostic>();
            actions = resolveActions(
                    rule.thenLines(), rule.actionMode(), walker.currentScope(), actionDiags);
            if (!actionDiags.isEmpty()) {
                return new RuleParseResult.Rejected(actionDiags);
            }
        }

        var tree = new RuleTree(rule.name(), conditions, actions, rule.actionMode(), ruleText);
        var validation = io.casehub.rule.language.verification.RuleValidation.validate(conditions, descriptor);
        if (!validation.passed()) {
            var diags = validation.errors().stream()
                    .map(f -> new RuleDiagnostic(RuleDiagnosticReason.CONSTRAINT_VIOLATION, 0, f.message()))
                    .toList();
            return new RuleParseResult.Rejected(diags);
        }
        return new RuleParseResult.Accepted(tree, validation);
    }

    private List<ActionResolution> resolveActions(List<String> thenLines, ActionMode mode,
                                                   CheckScope scope,
                                                   List<RuleDiagnostic> diagnostics) {
        if (thenLines.isEmpty()) return List.of();

        var actions = new ArrayList<ActionResolution>();
        for (String line : thenLines) {
            ActionResolution resolved = switch (mode) {
                case COMPILED -> {
                    var action = actionRegistry.resolve(line, scope);
                    yield action != null ? new ActionResolution.Compiled(action) : null;
                }
                case MCP_NORMALISED -> {
                    if (mcpResolver == null) {
                        diagnostics.add(new RuleDiagnostic(
                                RuleDiagnosticReason.ACTION_NOT_RESOLVED, 0,
                                "mcp-normalised mode requires an ActionResolver but none was provided"));
                        yield null;
                    }
                    yield mcpResolver.resolve(line, scope);
                }
            };
            if (resolved == null && !diagnostics.stream().anyMatch(d -> d.reason() == RuleDiagnosticReason.ACTION_NOT_RESOLVED)) {
                diagnostics.add(new RuleDiagnostic(
                        RuleDiagnosticReason.ACTION_NOT_RESOLVED, 0,
                        "Could not resolve action: " + line));
            }
            if (resolved != null) {
                actions.add(resolved);
            }
        }
        return actions;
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
