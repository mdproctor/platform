package io.casehub.rule.language.drl;

import io.casehub.rule.language.FiringAnalysis;
import io.casehub.rule.language.api.MemberId;
import io.casehub.rule.language.api.ModelDescriptor;
import io.casehub.rule.language.api.PropertyDescriptor;
import io.casehub.rule.language.api.TypeId;
import io.casehub.rule.language.api.tree.ActionResolution;
import io.casehub.rule.language.api.tree.AggregateKind;
import io.casehub.rule.language.api.tree.Clause;
import io.casehub.rule.language.api.tree.ConditionGroup;
import io.casehub.rule.language.api.tree.ConditionItem;
import io.casehub.rule.language.api.tree.Filter;
import io.casehub.rule.language.api.tree.Introduction;
import io.casehub.rule.language.api.tree.Op;
import io.casehub.rule.language.api.tree.RuleTree;
import io.casehub.rule.language.api.tree.Thing;
import io.casehub.rule.language.api.tree.Value;

import java.util.ArrayList;
import java.util.List;

public final class DrlPlanner {

    private DrlPlanner() {}

    public static DrlPlan plan(RuleTree rule, FiringAnalysis.FiringResult firingResult,
                               DroolsTarget target, ModelDescriptor descriptor) {
        var patterns         = new ArrayList<DrlPattern>();
        var accumulates      = new ArrayList<DrlAccumulate>();
        var sequencePatterns = new ArrayList<String>();

        collectPatterns(rule.conditions(), firingResult, descriptor, patterns, accumulates, sequencePatterns);

        var consequences = new ArrayList<String>();
        for (var ar : rule.actions()) {
            switch (ar) {
                case ActionResolution.Compiled c ->
                    consequences.add("channels[\"actions\"].send(\"" + c.action().id().id() + "\");");
                case ActionResolution.McpNormalised m ->
                    consequences.add(buildMcpConsequence(m));
            }
        }

        return new DrlPlan(rule.name(), target.packageName(), patterns, accumulates, consequences, sequencePatterns);
    }

    private static void collectPatterns(ConditionGroup group, FiringAnalysis.FiringResult firingResult,
                                        ModelDescriptor descriptor, List<DrlPattern> patterns,
                                        List<DrlAccumulate> accumulates, List<String> sequencePatterns) {
        for (var item : group.items()) {
            switch (item) {
                case ConditionItem.Intro intro -> {
                    var id       = intro.introduction().id();
                    var typeId   = intro.introduction().type();
                    var typeDesc = descriptor.type(typeId.name());
                    String javaType = typeDesc != null && typeDesc.javaClass() != null
                                      ? typeDesc.javaClass() : typeId.name();
                    String  bindVar     = "$b" + id.ordinal();
                    boolean existential = firingResult.isExistential(id);

                    var constraints = new ArrayList<String>();
                    var origin      = intro.introduction().origin();
                    if (origin instanceof Introduction.Origin.Related rel) {
                        constraints.add(findJoinConstraint(rel, descriptor));
                        if (!rel.filter().isEmpty()) {
                            constraints.add(buildFilterConstraint(rel.filter(), typeId, descriptor));
                        }
                    }

                    patterns.add(new DrlPattern(id, typeId, javaType, bindVar,
                                                existential, constraints));
                }
                case ConditionItem.Nested nested -> collectPatterns(nested.group(), firingResult, descriptor, patterns, accumulates, sequencePatterns);
                case ConditionItem.Line line -> {
                    if (line.clause() instanceof Clause.Compare compare
                        && compare.left() instanceof Value.Aggregate agg) {
                        accumulates.add(planAccumulate(agg, compare.op(), compare.right(), descriptor));
                    }
                }
                case ConditionItem.Sequence seqItem -> {
                    var typeMap = buildJavaTypeMap(descriptor);
                    var lines   = SequenceCompiler.compile(seqItem.sequence(), typeMap);
                    sequencePatterns.addAll(lines);
                }
            }
        }
    }

    private static DrlAccumulate planAccumulate(Value.Aggregate agg, Op op, Value right,
                                                ModelDescriptor descriptor) {
        // Find the target type from the relation
        String targetTypeName = null;
        for (var type : descriptor.allTypes()) {
            for (var rel : descriptor.relationsOf(type.name())) {
                if (rel.memberId().owner().equals(agg.relation().owner())
                    && rel.memberId().name().equals(agg.relation().name())) {
                    targetTypeName = rel.targetType();
                    break;
                }
            }
            if (targetTypeName != null) {break;}
        }
        var targetType = descriptor.type(targetTypeName);
        String sourceType = targetType != null && targetType.javaClass() != null
                            ? targetType.javaClass() : (targetTypeName != null ? targetTypeName : "Object");
        String simpleType = sourceType.contains(".") ? sourceType.substring(sourceType.lastIndexOf('.') + 1) : sourceType;
        String sourceVar  = "$" + simpleType.substring(0, 1).toLowerCase() + simpleType.substring(1);

        // Build source constraints (filter)
        var constraints = new ArrayList<String>();
        if (agg.filter() != null && !agg.filter().isEmpty()) {
            var typeId = new TypeId(agg.relation().owner().namespace(), targetTypeName);
            constraints.add(buildFilterConstraint(agg.filter(), typeId, descriptor));
        }

        // Property binding for SUM/MAX/MIN/AVG
        String propertyBinding = null;
        if (agg.property() != null && agg.kind() != AggregateKind.COUNT) {
            String propName = agg.property().name();
            String propVar  = "$" + propName;
            propertyBinding = propVar + " : " + propName;
        }

        // Owner variable
        String ownerVar = "$b0";
        if (agg.owner() instanceof Thing.Bound b) {
            ownerVar = "$b" + b.binding().ordinal();
        }
        // Find the java getter name for the relation
        String relationJavaName = agg.relation().name();
        outer:
        for (var type : descriptor.allTypes()) {
            for (var rel : descriptor.relationsOf(type.name())) {
                if (rel.memberId().owner().equals(agg.relation().owner())
                    && rel.memberId().name().equals(agg.relation().name())) {
                    relationJavaName = rel.javaName();
                    break outer;
                }
            }
        }
        String fromExpr = ownerVar + "." + relationJavaName;

        String function = switch (agg.kind()) {
            case COUNT -> "count";
            case SUM -> "sum";
            case HIGHEST -> "max";
            case LOWEST -> "min";
            case AVERAGE -> "average";
        };

        String functionArg;
        if (agg.kind() == AggregateKind.COUNT) {
            functionArg = "1";
        } else {
            functionArg = "$" + agg.property().name();
        }

        String resultVar = "$" + function + "Result";
        String constraintOp = switch (op) {
            case GT -> ">";
            case LT -> "<";
            case GE -> ">=";
            case LE -> "<=";
            case EQ -> "==";
            case NE -> "!=";
        };

        String constraintValue = renderLiteralValue(right);

        return new DrlAccumulate(sourceType, sourceVar, constraints, fromExpr,
                                 propertyBinding, resultVar, function, functionArg,
                                 constraintOp, constraintValue);
    }

    private static String renderLiteralValue(Value value) {
        if (value instanceof Value.Literal lit) {
            if (lit.value() instanceof Number n) {
                return n.toString();
            }
            return lit.text() != null ? lit.text() : String.valueOf(lit.value());
        }
        return "0";
    }


    private static String findJoinConstraint(Introduction.Origin.Related rel,
                                              ModelDescriptor descriptor) {
        String ownerVar = "$b" + rel.from().ordinal();
        for (var type : descriptor.allTypes()) {
            for (var rd : descriptor.relationsOf(type.name())) {
                if (rd.memberId().owner().equals(rel.relation().owner())
                        && rd.memberId().name().equals(rel.relation().name())) {
                    return "this memberOf " + ownerVar + "." + rd.javaName();
                }
            }
        }
        return "this memberOf " + ownerVar + "." + rel.relation().name();
    }

    private static String buildFilterConstraint(Filter filter, TypeId typeId,
                                                 ModelDescriptor descriptor) {
        if (filter.isEmpty()) return "";
        var sb = new StringBuilder();
        for (int i = 0; i < filter.values().size(); i++) {
            if (i > 0) sb.append(", ");
            var ev = filter.values().get(i);
            var prop = findProperty(ev.member(), typeId, descriptor);
            String javaName = prop != null ? prop.javaName() : ev.member().name();
            String javaType = prop != null ? prop.javaType() : "";
            sb.append(javaName).append(" == ").append(javaType).append(".").append(ev.constant());
        }
        return sb.toString();
    }

    private static PropertyDescriptor findProperty(MemberId memberId, TypeId typeId,
                                                    ModelDescriptor descriptor) {
        for (var pd : descriptor.propertiesOf(typeId.name())) {
            if (pd.memberId().equals(memberId)) return pd;
        }
        return null;
    }

    private static java.util.Map<io.casehub.rule.language.api.TypeId, String> buildJavaTypeMap(ModelDescriptor descriptor) {
        var map = new java.util.LinkedHashMap<io.casehub.rule.language.api.TypeId, String>();
        for (var type : descriptor.allTypes()) {
            var    typeId   = new io.casehub.rule.language.api.TypeId(descriptor.name(), type.name());
            String javaType = type.javaClass() != null ? type.javaClass() : type.name();
            map.put(typeId, javaType);
        }
        return map;
    }

    private static String buildMcpConsequence(ActionResolution.McpNormalised m) {
        var sb = new StringBuilder();
        sb.append("channels[\"actions\"].send(\"{\\\"type\\\":\\\"mcp-normalised\\\",");
        sb.append("\\\"tool\\\":\\\"").append(escapeJson(m.toolName())).append("\\\",");
        sb.append("\\\"params\\\":{");
        boolean first = true;
        for (var entry : m.parameterTemplate().entrySet()) {
            if (!first) {sb.append(",");}
            first = false;
            String value = entry.getValue();
            if (value.startsWith("$")) {
                String bindRef = resolveBindingRef(value);
                sb.append("\\\"").append(escapeJson(entry.getKey())).append("\\\":\\\"\" + ")
                  .append(bindRef).append(" + \"");
            } else {
                sb.append("\\\"").append(escapeJson(entry.getKey())).append("\\\":\\\"")
                  .append(escapeJson(value)).append("\\\"");
            }
        }
        sb.append("},");
        sb.append("\\\"source\\\":\\\"").append(escapeJson(m.sourceText())).append("\\\"");
        sb.append("}\");");
        return sb.toString();
    }

    private static String escapeJson(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static String resolveBindingRef(String ref) {
        if (ref.contains(".")) {
            String indexStr = ref.substring(1, ref.indexOf('.'));
            String field    = ref.substring(ref.indexOf('.') + 1);
            String getter   = "get" + Character.toUpperCase(field.charAt(0)) + field.substring(1) + "()";
            return "$b" + indexStr + "." + getter;
        }
        return "$b" + ref.substring(1);
    }
}
