package io.casehub.rule.language;

import io.casehub.rule.language.StructuralTree.StructuralGroup;
import io.casehub.rule.language.StructuralTree.StructuralItem;
import io.casehub.rule.language.api.CheckScope;
import io.casehub.rule.language.api.ClauseResult;
import io.casehub.rule.language.api.Diagnostic;
import io.casehub.rule.language.api.ModelDescriptor;
import io.casehub.rule.language.api.RelationId;
import io.casehub.rule.language.api.TypeDescriptor;
import io.casehub.rule.language.api.TypeId;
import io.casehub.rule.language.api.tree.BindingId;
import io.casehub.rule.language.api.tree.Clause;
import io.casehub.rule.language.api.tree.ConditionGroup;
import io.casehub.rule.language.api.tree.ConditionItem;
import io.casehub.rule.language.api.tree.GroupKind;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class ScopeWalker {

    private final ClauseChecker checker;
    private final ModelDescriptor descriptor;
    private final Map<BindingId, TypeId> bindings = new LinkedHashMap<>();
    private final List<RuleDiagnostic> diagnostics = new ArrayList<>();
    private int nextOrdinal = 0;

    ScopeWalker(ClauseChecker checker, ModelDescriptor descriptor) {
        this.checker = checker;
        this.descriptor = descriptor;
    }

    ConditionGroup walk(StructuralGroup group) {
        GroupKind kind  = parseGroupKind(group.keyword());
        var       items = new ArrayList<ConditionItem>();

        for (var item : group.items()) {
            switch (item) {
                case StructuralItem.Line line -> {
                    var clauseItem = checkLine(line.text(), line.lineNumber());
                    if (clauseItem != null) {items.add(clauseItem);}
                }
                case StructuralItem.Group sub -> {
                    var nested = walk(sub.group());
                    items.add(new ConditionItem.Nested(nested));
                }
                case StructuralItem.Sequence seqItem -> {
                    var seqDiags = new ArrayList<RuleDiagnostic>();
                    var seq      = SequenceParser.parse(seqItem, descriptor, seqDiags);
                    diagnostics.addAll(seqDiags);
                    if (seqDiags.stream().noneMatch(d -> d.reason() == RuleDiagnosticReason.CLAUSE_REJECTED)) {
                        items.add(new ConditionItem.Sequence(seq));
                    }
                }
            }
        }

        return new ConditionGroup(kind, items);
    }

    List<RuleDiagnostic> diagnostics() { return List.copyOf(diagnostics); }

    CheckScope currentScope() {
        var entries = new ArrayList<CheckScope.ScopeEntry>();
        boolean hasRootSubject = false;
        for (var e : bindings.entrySet()) {
            if (e.getKey().ordinal() == 0) hasRootSubject = true;
            entries.add(new CheckScope.ScopeEntry(e.getKey(), e.getValue(), null, false));
        }
        if (!hasRootSubject) {
            var firstType = descriptor.allTypes().iterator().next();
            if (firstType != null) {
                entries.add(0, new CheckScope.ScopeEntry(
                        new BindingId(0),
                        new TypeId(descriptor.name(), firstType.name()),
                        null, true));
            }
        }
        return new CheckScope(entries);
    }


    private ConditionItem checkLine(String text, int lineNumber) {
        var typesToTry = new ArrayList<TypeDescriptor>();
        var implicit   = findImplicitSubject();
        if (implicit != null) {
            typesToTry.add(implicit);
        }
        for (var td : descriptor.allTypes()) {
            if (!typesToTry.contains(td)) {typesToTry.add(td);}
        }

        Diagnostic bestDiagnostic = null;
        for (var rootType : typesToTry) {
            var result = checker.check(text, rootType);
            if (result instanceof ClauseResult.Accepted a) {
                registerIntroductions(a.tree());
                return new ConditionItem.Line(a.tree());
            }
            if (result instanceof ClauseResult.Rejected r) {
                if (bestDiagnostic == null || !r.diagnostic().exampleLines().isEmpty()) {
                    bestDiagnostic = r.diagnostic();
                }
            }
        }

        var message = new StringBuilder("Rejected: ").append(text);
        if (bestDiagnostic != null && !bestDiagnostic.exampleLines().isEmpty()) {
            message.append(". Try instead:");
            for (var ex : bestDiagnostic.exampleLines()) {
                message.append("\n  - ").append(ex);
            }
        }
        diagnostics.add(new RuleDiagnostic(RuleDiagnosticReason.CLAUSE_REJECTED,
                                           lineNumber, message.toString()));
        return null;
    }

    private void registerIntroductions(Clause clause) {
        if (clause instanceof Clause.Exists e && e.relation() != null) {
            var targetTypeName = findTargetType(e.relation());
            if (targetTypeName != null) {
                var td = descriptor.type(targetTypeName);
                if (td != null) {
                    var bid = new BindingId(nextOrdinal++);
                    bindings.put(bid, new TypeId(descriptor.name(), td.name()));
                }
            }
        }
    }

    private String findTargetType(RelationId relId) {
        for (var type : descriptor.allTypes()) {
            for (var rel : descriptor.relationsOf(type.name())) {
                if (rel.memberId().owner().equals(relId.owner())
                        && rel.memberId().name().equals(relId.name())) {
                    return rel.targetType();
                }
            }
        }
        return null;
    }

    private TypeDescriptor findImplicitSubject() {
        if (bindings.isEmpty()) return null;
        var firstType = bindings.values().iterator().next();
        return descriptor.type(firstType.name());
    }

    private TypeDescriptor firstType() {
        var types = descriptor.allTypes();
        return types.isEmpty() ? null : types.iterator().next();
    }

    private static GroupKind parseGroupKind(String keyword) {
        return switch (keyword) {
            case "all of" -> GroupKind.All.INSTANCE;
            case "any of" -> GroupKind.Any.INSTANCE;
            case "none of" -> GroupKind.None.INSTANCE;
            case "exactly one of" -> GroupKind.ExactlyOne.INSTANCE;
            default -> {
                if (keyword.startsWith("at least ")) {
                    String num = keyword.substring(9, keyword.indexOf(" of"));
                    yield new GroupKind.AtLeast(Integer.parseInt(num.trim()));
                }
                yield GroupKind.All.INSTANCE;
            }
        };
    }
}
