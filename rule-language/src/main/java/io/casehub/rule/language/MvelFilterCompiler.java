package io.casehub.rule.language;

import io.casehub.rule.language.api.EnumValueId;
import io.casehub.rule.language.api.MemberId;
import io.casehub.rule.language.api.ModelDescriptor;
import io.casehub.rule.language.api.PropertyDescriptor;
import io.casehub.rule.language.api.RelationDescriptor;
import io.casehub.rule.language.api.RelationId;
import io.casehub.rule.language.api.TypeDescriptor;
import io.casehub.rule.language.api.ValueKind;
import io.casehub.rule.language.api.tree.Clause;
import io.casehub.rule.language.api.tree.Filter;
import io.casehub.rule.language.api.tree.Op;
import io.casehub.rule.language.api.tree.Quantity;
import io.casehub.rule.language.api.tree.Thing;
import io.casehub.rule.language.api.tree.Value;

import java.math.BigDecimal;
import java.util.Objects;

/**
 * Compiles a clause tree to an MVEL expression that can be evaluated by the
 * {@code SubscriptionEngine} as a subscription filter.
 * <p>
 * The compiler emits MVEL text — it does not depend on the subscriptions module.
 * The filter evaluates over a {@code Map<String, Object>} built from the event
 * object by the subscription engine's {@code extractProperties()}.
 * <p>
 * Usage:
 * <pre>{@code
 * ModelDescriptor billing = new ReflectionModelProvider().build("billing", Customer.class);
 * MvelFilterCompiler compiler = new MvelFilterCompiler(billing);
 *
 * // Compile a clause tree
 * ClauseResult result = ClauseChecker.forModel(billing)
 *         .check("the invoice total is over $10,000", billing.type("Invoice"));
 * if (result instanceof ClauseResult.Accepted a) {
 *     String mvel = compiler.compile(a.tree(), billing.type("Invoice"));
 *     // mvel: "total.compareTo(new java.math.BigDecimal(\"10000\")) > 0"
 * }
 * }</pre>
 * <p>
 * <b>Does not compile</b> (throws {@link NotCompilable}):
 * <ul>
 *   <li>Change clauses — a filter sees only the current state</li>
 *   <li>Reverse navigation — the related things are not in the event</li>
 *   <li>Quantities over all things of a type — a filter sees one event</li>
 * </ul>
 */
public final class MvelFilterCompiler {

    private final ModelDescriptor descriptor;

    public MvelFilterCompiler(ModelDescriptor descriptor) {
        this.descriptor = Objects.requireNonNull(descriptor, "descriptor");
    }

    /**
     * Compile a clause tree to MVEL text.
     *
     * @param clause   the normalised clause tree
     * @param rootType the root type of this clause
     * @return MVEL expression text
     * @throws NotCompilable if the clause kind has no filter form
     */
    public String compile(Clause clause, TypeDescriptor rootType) {
        return compileClause(clause, rootType);
    }

    private String compileClause(Clause clause, TypeDescriptor rootType) {
        return switch (clause) {
            case Clause.Compare c -> compileCompare(c, rootType);
            case Clause.Between b -> compileBetween(b, rootType);
            case Clause.State s -> compileState(s, rootType);
            case Clause.Exists e -> compileExists(e, rootType);
            case Clause.SameThing st -> compileSameThing(st, rootType);
            case Clause.DateRelation d -> compileDateRelation(d, rootType);
            case Clause.Change ch -> throw new NotCompilable(
                    "Change clause (" + ch.kind() + "): a filter sees only the event's current state, not the previous value");
            case Clause.Not n -> "!(" + compileClause(n.clause(), rootType) + ")";
            case Clause.NameType nt -> throw new NotCompilable(
                    "NameType clause: name-typing statements cannot be compiled to MVEL filters");
        };
    }

    // ── Comparison ──────────────────────────────────────────────

    private String compileCompare(Clause.Compare c, TypeDescriptor rootType) {
        String left = compileValue(c.left(), rootType);
        String right = compileValue(c.right(), rootType);
        ValueKind kind = inferKind(c.left(), rootType);

        if (kind == ValueKind.MONEY) {
            String op = switch (c.op()) {
                case GT -> "> 0";
                case LT -> "< 0";
                case GE -> ">= 0";
                case LE -> "<= 0";
                case EQ -> "== 0";
                case NE -> "!= 0";
            };
            return left + ".compareTo(" + right + ") " + op;
        }

        if (kind == ValueKind.TEXT) {
            return switch (c.op()) {
                case EQ -> "java.util.Objects.equals(" + left + ", " + right + ")";
                case NE -> "!java.util.Objects.equals(" + left + ", " + right + ")";
                default -> left + " " + opSymbol(c.op()) + " " + right;
            };
        }

        return left + " " + opSymbol(c.op()) + " " + right;
    }

    private String compileBetween(Clause.Between b, TypeDescriptor rootType) {
        String v = compileValue(b.value(), rootType);
        String low = compileValue(b.low(), rootType);
        String high = compileValue(b.high(), rootType);
        ValueKind kind = inferKind(b.value(), rootType);

        if (kind == ValueKind.MONEY) {
            return "(" + v + ".compareTo(" + low + ") >= 0 && " +
                    v + ".compareTo(" + high + ") <= 0)";
        }
        return "(" + v + " >= " + low + " && " + v + " <= " + high + ")";
    }

    // ── State ───────────────────────────────────────────────────

    private String compileState(Clause.State s, TypeDescriptor rootType) {
        String thing = compileThing(s.thing(), rootType);
        String prop = findPropertyJavaName(s.property(), rootType);
        String enumConst = findEnumConstantById(s.value(), rootType);
        String access = thing.isEmpty() ? prop : thing + "." + prop;
        String eq = s.negated() ? " != " : " == ";
        return access + eq + enumConst;
    }

    // ── Existence / Possession ──────────────────────────────────

    private String compileExists(Clause.Exists e, TypeDescriptor rootType) {
        String owner = compileThing(e.owner(), rootType);
        String coll = collectionAccess(owner, e.relation());

        String filterPred = e.filter() != null ? buildFilterPredicate(e.filter(), e.relation(), rootType) : null;

        return switch (e.quantity()) {
            case Quantity.Some s -> filterPred != null
                    ? coll + ".stream().anyMatch(x -> " + filterPred + ")"
                    : "!" + coll + ".isEmpty()";
            case Quantity.None n -> filterPred != null
                    ? coll + ".stream().noneMatch(x -> " + filterPred + ")"
                    : coll + ".isEmpty()";
            case Quantity.AtLeast al -> filterPred != null
                    ? coll + ".stream().filter(x -> " + filterPred + ").count() >= " + al.n()
                    : coll + ".size() >= " + al.n();
            case Quantity.AtMost am -> filterPred != null
                    ? coll + ".stream().filter(x -> " + filterPred + ").count() <= " + am.n()
                    : coll + ".size() <= " + am.n();
            case Quantity.Exactly ex -> filterPred != null
                    ? coll + ".stream().filter(x -> " + filterPred + ").count() == " + ex.n()
                    : coll + ".size() == " + ex.n();
        };
    }

    // ── Same/different ──────────────────────────────────────────

    private String compileSameThing(Clause.SameThing st, TypeDescriptor rootType) {
        String a = compileThing(st.a(), rootType);
        String b = compileThing(st.b(), rootType);
        String eq = "java.util.Objects.equals(" + a + ", " + b + ")";
        return st.negated() ? "!" + eq : eq;
    }

    // ── Date ────────────────────────────────────────────────────

    private String compileDateRelation(Clause.DateRelation d, TypeDescriptor rootType) {
        String date = compileValue(d.date(), rootType);

        if (d.other() == null) {
            // Against now
            String now = "java.time.LocalDate.now()";
            String dur = d.duration() != null ? String.valueOf(d.duration().toDays()) : "0";
            return switch (d.op()) {
                case MORE_THAN_AGO -> "java.time.temporal.ChronoUnit.DAYS.between(" + date + ", " + now + ") > " + dur;
                case WITHIN_LAST -> "java.time.temporal.ChronoUnit.DAYS.between(" + date + ", " + now + ") <= " + dur;
                case WITHIN_NEXT -> "java.time.temporal.ChronoUnit.DAYS.between(" + now + ", " + date + ") <= " + dur;
                case MORE_THAN_AWAY -> "java.time.temporal.ChronoUnit.DAYS.between(" + now + ", " + date + ") > " + dur;
                default -> throw new NotCompilable("Date op " + d.op() + " against now not supported");
            };
        }

        String other = compileValue(d.other(), rootType);
        if (d.duration() != null) {
            String dur = String.valueOf(d.duration().toDays());
            return switch (d.op()) {
                case WITHIN_OF -> "Math.abs(java.time.temporal.ChronoUnit.DAYS.between(" + date + ", " + other + ")) <= " + dur;
                case WITHIN_AFTER -> "{ long _d = java.time.temporal.ChronoUnit.DAYS.between(" + other + ", " + date + "); _d >= 0 && _d <= " + dur + "; }";
                case WITHIN_BEFORE -> "{ long _d = java.time.temporal.ChronoUnit.DAYS.between(" + date + ", " + other + "); _d >= 0 && _d <= " + dur + "; }";
                case MORE_THAN_AFTER -> "java.time.temporal.ChronoUnit.DAYS.between(" + other + ", " + date + ") > " + dur;
                case MORE_THAN_BEFORE -> "java.time.temporal.ChronoUnit.DAYS.between(" + date + ", " + other + ") > " + dur;
                default -> throw new NotCompilable("Date distance op " + d.op() + " not supported");
            };
        }

        return switch (d.op()) {
            case BEFORE -> date + ".isBefore(" + other + ")";
            case AFTER -> date + ".isAfter(" + other + ")";
            case ON_OR_BEFORE -> "!" + date + ".isAfter(" + other + ")";
            case ON_OR_AFTER -> "!" + date + ".isBefore(" + other + ")";
            case SAME_DAY -> date + ".equals(" + other + ")";
            default -> throw new NotCompilable("Date op " + d.op() + " not supported");
        };
    }

    // ── Thing compilation ───────────────────────────────────────

    private String compileThing(Thing thing, TypeDescriptor rootType) {
        return switch (thing) {
            case Thing.Bound b -> ""; // bound properties are top-level keys
            case Thing.Nav nav -> compileNav(nav, rootType);
            case Thing.Select sel -> throw new NotCompilable("Selection in filter not yet supported");
            case Thing.Named n -> throw new NotCompilable("Named thing in filter not yet supported");
        };
    }

    private String compileNav(Thing.Nav nav, TypeDescriptor rootType) {
        String base = compileThing(nav.from(), rootType);
        RelationDescriptor rd = findRelation(nav.relation());
        String javaName = rd.javaName();
        if (rd.direction() == RelationDescriptor.Direction.INVERSE) {
            throw new NotCompilable("Reverse navigation (" + rd.targetType() +
                    " → " + rd.sourceType() + "): the related things are not in the event");
        }
        return base.isEmpty() ? javaName : base + "." + javaName;
    }

    // ── Value compilation ───────────────────────────────────────

    private String compileValue(Value value, TypeDescriptor rootType) {
        return switch (value) {
            case Value.Literal lit -> compileLiteral(lit);
            case Value.Prop prop -> compileProp(prop, rootType);
            case Value.Aggregate agg -> throw new NotCompilable(
                    "Aggregate expressions execute in the rule engine (DRL), not in MVEL event filters");
            case Value.Times times -> compileValue(times.operand(), rootType) +
                    " * " + times.n();
        };
    }

    private String compileLiteral(Value.Literal lit) {
        if (lit.value() instanceof BigDecimal bd) {
            return "new java.math.BigDecimal(\"" + bd.toPlainString() + "\")";
        }
        if (lit.value() instanceof String s) {
            return "\"" + s + "\"";
        }
        return String.valueOf(lit.value());
    }

    private String compileProp(Value.Prop prop, TypeDescriptor rootType) {
        String thing = compileThing(prop.thing(), rootType);
        String javaName = findPropertyJavaName(prop.property(), rootType);
        return thing.isEmpty() ? javaName : thing + "." + javaName;
    }

    // ── Helpers ─────────────────────────────────────────────────

    private static String opSymbol(Op op) {
        return switch (op) {
            case GT -> ">";
            case LT -> "<";
            case GE -> ">=";
            case LE -> "<=";
            case EQ -> "==";
            case NE -> "!=";
        };
    }

    private ValueKind inferKind(Value value, TypeDescriptor rootType) {
        if (value instanceof Value.Prop prop) {
            return findProperty(prop.property(), rootType).valueKind();
        }
        if (value instanceof Value.Literal lit) {
            if (lit.value() instanceof BigDecimal) return ValueKind.MONEY;
            if (lit.value() instanceof Integer || lit.value() instanceof Long) return ValueKind.NUMBER;
            if (lit.value() instanceof String) return ValueKind.TEXT;
        }
        return ValueKind.NUMBER;
    }

    private String findPropertyJavaName(MemberId memberId, TypeDescriptor rootType) {
        return findProperty(memberId, rootType).javaName();
    }

    private PropertyDescriptor findProperty(MemberId memberId, TypeDescriptor rootType) {
        // Search in the root type first, then all types
        for (var prop : descriptor.propertiesOf(rootType.name())) {
            if (prop.memberId().equals(memberId)) return prop;
        }
        for (var type : descriptor.allTypes()) {
            for (var prop : descriptor.propertiesOf(type.name())) {
                if (prop.memberId().equals(memberId)) return prop;
            }
        }
        throw new NotCompilable("Property not found: " + memberId);
    }

    private String findEnumConstantById(EnumValueId enumValueId, TypeDescriptor rootType) {
        var prop = findProperty(enumValueId.member(), rootType);
        return prop.javaType() + "." + enumValueId.constant();
    }

    private RelationDescriptor findRelation(RelationId relId) {
        for (var type : descriptor.allTypes()) {
            for (var rel : descriptor.relationsOf(type.name())) {
                if (rel.memberId().owner().equals(relId.owner())
                        && rel.memberId().name().equals(relId.name())) {
                    return rel;
                }
            }
        }
        throw new NotCompilable("Relation not found: " + relId);
    }

    private String collectionAccess(String owner, RelationId relation) {
        if (relation == null) throw new NotCompilable("No relation for existence check");
        RelationDescriptor rd = findRelation(relation);
        String javaName = rd.javaName();
        return owner.isEmpty() ? javaName : owner + "." + javaName;
    }

    private String buildFilterPredicate(Filter filter, RelationId relation, TypeDescriptor rootType) {
        if (!filter.isEmpty()) {
            RelationDescriptor rd = findRelation(relation);
            TypeDescriptor targetType = descriptor.type(rd.targetType());
            if (targetType == null) targetType = rootType;
            var enumValue = filter.values().get(0);
            String prop = findPropertyJavaName(enumValue.member(), targetType);
            String enumConst = findEnumConstantById(enumValue, targetType);
            return "x." + prop + " == " + enumConst;
        }
        return "true";
    }
}
