package io.casehub.rule.language;

import io.casehub.rule.language.api.EnumValueDescriptor;
import io.casehub.rule.language.api.EnumValueId;
import io.casehub.rule.language.api.MemberId;
import io.casehub.rule.language.api.ModelDescriptor;
import io.casehub.rule.language.api.PropertyDescriptor;
import io.casehub.rule.language.api.RelationId;
import io.casehub.rule.language.api.TypeDescriptor;
import io.casehub.rule.language.api.ValueKind;
import io.casehub.rule.language.api.tree.AggregateKind;
import io.casehub.rule.language.api.tree.BindingId;
import io.casehub.rule.language.api.tree.ChangeKind;
import io.casehub.rule.language.api.tree.Clause;
import io.casehub.rule.language.api.tree.DateOp;
import io.casehub.rule.language.api.tree.Filter;
import io.casehub.rule.language.api.tree.Op;
import io.casehub.rule.language.api.tree.Quantity;
import io.casehub.rule.language.api.tree.Thing;
import io.casehub.rule.language.api.tree.Value;
import io.casehub.rule.language.api.tree.Window;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;


/**
 * Binds resolved slot phrases to tree nodes based on the clause shape key.
 * <p>
 * Each shape key (GT, LT, HAS, etc.) produces a specific tree node type.
 * The binder takes the resolved phrases from the phrase resolver and assembles
 * them into a {@link Clause} tree.
 * <p>
 * From spec §5 step 5 and §7.
 */
public final class ClauseBinder {

    private static final Thing IMPLICIT_SUBJECT = new Thing.Bound(new BindingId(0));

    private ClauseBinder() {}

    public static List<Clause> bind(String shapeKey, Map<String, ResolvedPhrase> slots,
                                     ModelDescriptor descriptor) {
        List<Clause> results = new ArrayList<>();

        switch (shapeKey) {
            case "GT" -> bindComparison(Op.GT, slots, results);
            case "LT" -> bindComparison(Op.LT, slots, results);
            case "GE" -> bindComparison(Op.GE, slots, results);
            case "LE" -> bindComparison(Op.LE, slots, results);
            case "EQ" -> bindEq(false, slots, results, descriptor);
            case "NE" -> bindEq(true, slots, results, descriptor);
            case "BETWEEN" -> bindBetween(slots, results);

            case "HAS" -> bindHas(slots, results, descriptor);
            case "HAS_NO" -> bindHasNo(slots, results, descriptor);
            case "HAS_NO_OTHER" -> bindHasNo(slots, results, descriptor);
            case "HAS_GE" -> bindHasN(Op.GE, slots, results, descriptor);
            case "HAS_LE" -> bindHasN(Op.LE, slots, results, descriptor);
            case "HAS_EQ" -> bindHasN(Op.EQ, slots, results, descriptor);

            case "HAD" -> bindHad(false, slots, results);
            case "HAD_NO" -> bindHad(true, slots, results);

            case "EXISTS" -> bindExists(slots, results, descriptor);
            case "NOT_EXISTS" -> bindNotExists(slots, results, descriptor);

            case "AGO_GT" -> bindDateNow(DateOp.MORE_THAN_AGO, slots, results);
            case "WITHIN_LAST" -> bindDateNow(DateOp.WITHIN_LAST, slots, results);
            case "WITHIN_NEXT" -> bindDateNow(DateOp.WITHIN_NEXT, slots, results);
            case "AWAY_GT" -> bindDateNow(DateOp.MORE_THAN_AWAY, slots, results);

            case "BEFORE" -> bindDateRel(DateOp.BEFORE, slots, results);
            case "AFTER" -> bindDateRel(DateOp.AFTER, slots, results);
            case "ON_OR_BEFORE" -> bindDateRel(DateOp.ON_OR_BEFORE, slots, results);
            case "ON_OR_AFTER" -> bindDateRel(DateOp.ON_OR_AFTER, slots, results);
            case "SAME_DAY" -> bindDateRel(DateOp.SAME_DAY, slots, results);

            case "WITHIN_OF" -> bindDateDist(DateOp.WITHIN_OF, slots, results);
            case "WITHIN_AFTER" -> bindDateDist(DateOp.WITHIN_AFTER, slots, results);
            case "WITHIN_BEFORE" -> bindDateDist(DateOp.WITHIN_BEFORE, slots, results);
            case "GT_AFTER" -> bindDateDist(DateOp.MORE_THAN_AFTER, slots, results);
            case "GT_BEFORE" -> bindDateDist(DateOp.MORE_THAN_BEFORE, slots, results);

            case "BECOMES" -> bindBecomes(slots, results);
            case "DROPS_BELOW" -> bindChange(ChangeKind.DROPS_BELOW, slots, results);
            case "RISES_ABOVE" -> bindChange(ChangeKind.RISES_ABOVE, slots, results);

            case "SAME" -> bindSame(false, slots, results);
            case "DIFFERENT" -> bindSame(true, slots, results);

            case "COUNT_GT", "COUNT_LT", "COUNT_GE", "COUNT_LE",
                 "SUM_GT", "SUM_LT", "SUM_GE", "SUM_LE",
                 "HIGHEST_GT", "HIGHEST_LT", "HIGHEST_GE", "HIGHEST_LE",
                 "LOWEST_GT", "LOWEST_LT", "LOWEST_GE", "LOWEST_LE",
                 "AVERAGE_GT", "AVERAGE_LT", "AVERAGE_GE", "AVERAGE_LE" ->
                bindAggregate(shapeKey, slots, results, descriptor);

            default -> {
                if (shapeKey.startsWith("NAME_TYPE_")) {
                    String typeName = shapeKey.substring("NAME_TYPE_".length());
                    bindNameType(typeName, slots, results, descriptor);
                }
            }
        }

        return results;
    }

    // ── Comparison binding ──────────────────────────────────────

    private static void bindComparison(Op op, Map<String, ResolvedPhrase> slots, List<Clause> results) {
        Value left = toValue(slots.get("property"));
        Value right = toValue(slots.get("value"));
        if (left != null && right != null) {
            results.add(new Clause.Compare(left, op, right));
        }
    }

    private static void bindEq(boolean negated, Map<String, ResolvedPhrase> slots, List<Clause> results,
                                ModelDescriptor descriptor) {
        ResolvedPhrase propPhrase = slots.get("property");
        ResolvedPhrase valPhrase = slots.get("value");
        if (propPhrase == null || valPhrase == null) return;

        // If the value is a state word, produce a State clause.
        // The "property" slot may contain a thing reference (e.g. "the invoice is overdue"
        // where "the invoice" is the thing, not a property).
        if (valPhrase instanceof ResolvedPhrase.StateWord sw) {
            Thing thing;
            if (propPhrase instanceof ResolvedPhrase.ThingRef tr) {
                thing = tr.thing();
            } else {
                thing = toThing(propPhrase);
                if (thing == null) thing = IMPLICIT_SUBJECT;
            }
            results.add(new Clause.State(thing, sw.property().memberId(),
                    toEnumValueId(sw.property(), sw.word()), negated));
            return;
        }

        // Otherwise a comparison with EQ/NE
        Value left = toValue(propPhrase);
        Value right = toValue(valPhrase);
        if (left != null && right != null) {
            results.add(new Clause.Compare(left, negated ? Op.NE : Op.EQ, right));
        }
    }

    private static void bindBetween(Map<String, ResolvedPhrase> slots, List<Clause> results) {
        Value v = toValue(slots.get("property"));
        Value low = toValue(slots.get("low"));
        Value high = toValue(slots.get("high"));
        if (v != null && low != null && high != null) {
            results.add(new Clause.Between(v, low, high));
        }
    }

    // ── Possession binding ──────────────────────────────────────

    private static void bindHas(Map<String, ResolvedPhrase> slots, List<Clause> results,
                                 ModelDescriptor descriptor) {
        ResolvedPhrase thingPhrase = slots.get("thing");
        if (thingPhrase instanceof ResolvedPhrase.ThingIntro ti) {
            Thing owner = toThing(slots.get("owner"));
            if (owner == null) owner = IMPLICIT_SUBJECT;
            Filter filter = ti.stateWord() != null ? stateFilter(ti, ti.stateWord(), descriptor) : null;
            results.add(new Clause.Exists(owner, ti.relation(), filter, null, Quantity.SOME));
        }
    }

    private static void bindHasNo(Map<String, ResolvedPhrase> slots, List<Clause> results,
                                   ModelDescriptor descriptor) {
        ResolvedPhrase thingsPhrase = slots.get("things");
        if (thingsPhrase instanceof ResolvedPhrase.ThingIntro ti) {
            Thing owner = toThing(slots.get("owner"));
            if (owner == null) owner = IMPLICIT_SUBJECT;
            Filter filter = ti.stateWord() != null ? stateFilter(ti, ti.stateWord(), descriptor) : null;
            results.add(new Clause.Exists(owner, ti.relation(), filter, null, Quantity.NONE));
        }
    }

    private static void bindHasN(Op quantityOp, Map<String, ResolvedPhrase> slots, List<Clause> results,
                                   ModelDescriptor descriptor) {
        ResolvedPhrase countThings = slots.get("count-things");
        if (countThings instanceof ResolvedPhrase.CountThings ct) {
            Thing owner = toThing(slots.get("owner"));
            if (owner == null) owner = IMPLICIT_SUBJECT;
            Filter filter = ct.stateWord() != null ?
                    stateFilterForType(ct.type(), ct.stateWord(), descriptor) : null;
            Quantity q = switch (quantityOp) {
                case GE -> Quantity.atLeast(ct.count());
                case LE -> Quantity.atMost(ct.count());
                case EQ -> Quantity.exactly(ct.count());
                default -> Quantity.atLeast(ct.count());
            };
            results.add(new Clause.Exists(owner, ct.relation(), filter, null, q));
        }
    }

    // ── Windowed possession ─────────────────────────────────────

    private static void bindHad(boolean negated, Map<String, ResolvedPhrase> slots, List<Clause> results) {
        ResolvedPhrase thingsPhrase = slots.get("things");
        ResolvedPhrase durationPhrase = slots.get("duration");
        if (thingsPhrase instanceof ResolvedPhrase.ThingIntro ti
                && durationPhrase instanceof ResolvedPhrase.DurationValue dv) {
            Thing owner = toThing(slots.get("owner"));
            if (owner == null) owner = IMPLICIT_SUBJECT;
            Window window = new Window(dv.duration(), null, Window.WindowRelation.LAST);
            Quantity q = negated ? Quantity.NONE : Quantity.SOME;
            results.add(new Clause.Exists(owner, ti.relation(), null, window, q));
        }
    }

    // ── Existence ───────────────────────────────────────────────

    private static void bindExists(Map<String, ResolvedPhrase> slots, List<Clause> results,
                                     ModelDescriptor descriptor) {
        ResolvedPhrase thingPhrase = slots.get("thing");
        if (thingPhrase instanceof ResolvedPhrase.ThingIntro ti) {
            Filter filter = ti.stateWord() != null ? stateFilter(ti, ti.stateWord(), descriptor) : null;
            results.add(new Clause.Exists(IMPLICIT_SUBJECT, ti.relation(), filter, null, Quantity.SOME));
        }
    }

    private static void bindNotExists(Map<String, ResolvedPhrase> slots, List<Clause> results,
                                       ModelDescriptor descriptor) {
        ResolvedPhrase thingsPhrase = slots.get("things");
        if (thingsPhrase instanceof ResolvedPhrase.ThingIntro ti) {
            Filter filter = ti.stateWord() != null ? stateFilter(ti, ti.stateWord(), descriptor) : null;
            results.add(new Clause.Exists(IMPLICIT_SUBJECT, ti.relation(), filter, null, Quantity.NONE));
        }
    }

    // ── Date binding ────────────────────────────────────────────

    private static void bindDateNow(DateOp op, Map<String, ResolvedPhrase> slots, List<Clause> results) {
        Value date = toValue(slots.get("date"));
        ResolvedPhrase durPhrase = slots.get("duration");
        if (date != null && durPhrase instanceof ResolvedPhrase.DurationValue dv) {
            results.add(new Clause.DateRelation(date, op, dv.duration(), null));
        }
    }

    private static void bindDateRel(DateOp op, Map<String, ResolvedPhrase> slots, List<Clause> results) {
        Value date = toValue(slots.get("date"));
        Value other = toValue(slots.get("other-date"));
        if (date != null && other != null) {
            results.add(new Clause.DateRelation(date, op, null, other));
        }
    }

    private static void bindDateDist(DateOp op, Map<String, ResolvedPhrase> slots, List<Clause> results) {
        Value date = toValue(slots.get("date"));
        Value other = toValue(slots.get("other-date"));
        ResolvedPhrase durPhrase = slots.get("duration");
        if (date != null && other != null && durPhrase instanceof ResolvedPhrase.DurationValue dv) {
            results.add(new Clause.DateRelation(date, op, dv.duration(), other));
        }
    }

    // ── Change binding ──────────────────────────────────────────

    private static void bindBecomes(Map<String, ResolvedPhrase> slots, List<Clause> results) {
        ResolvedPhrase thingPhrase = slots.get("thing");
        ResolvedPhrase valPhrase = slots.get("value");
        if (valPhrase instanceof ResolvedPhrase.StateWord sw) {
            Thing thing = toThing(thingPhrase);
            if (thing == null) thing = IMPLICIT_SUBJECT;
            results.add(new Clause.Change(thing, sw.property().memberId(), ChangeKind.BECOMES, null));
        }
    }

    private static void bindChange(ChangeKind kind, Map<String, ResolvedPhrase> slots, List<Clause> results) {
        Value prop = toValue(slots.get("property"));
        Value val = toValue(slots.get("value"));
        if (prop instanceof Value.Prop pp && val != null) {
            results.add(new Clause.Change(pp.thing(), pp.property(), kind, val));
        }
    }

    // ── Same/different binding ──────────────────────────────────

    private static void bindSame(boolean different, Map<String, ResolvedPhrase> slots, List<Clause> results) {
        Thing a = toThing(slots.get("thing"));
        Thing b = toThing(slots.get("other-thing"));
        if (a != null && b != null) {
            results.add(new Clause.SameThing(a, b, different));
        }
    }

    private static void bindNameType(String typeName, Map<String, ResolvedPhrase> slots,
                                     List<Clause> results, ModelDescriptor descriptor) {
        var valueSlot = slots.get("name");
        if (valueSlot instanceof ResolvedPhrase.LiteralValue lit) {
            String         name = lit.literal().text();
            TypeDescriptor td   = descriptor.type(typeName);
            if (td != null) {
                var typeId = new io.casehub.rule.language.api.TypeId(
                        descriptor.name(), typeName);
                results.add(new Clause.NameType(name, typeId));
            }
        }
    }


    private static void bindAggregate(String shapeKey, Map<String, ResolvedPhrase> slots,
                                      List<Clause> results, ModelDescriptor descriptor) {
        int           underscore = shapeKey.lastIndexOf('_');
        String        kindStr    = shapeKey.substring(0, underscore);
        String        opStr      = shapeKey.substring(underscore + 1);
        AggregateKind kind       = AggregateKind.valueOf(kindStr);
        Op            op         = Op.valueOf(opStr);

        Thing owner = toThing(slots.get("owner"));
        if (owner == null) {owner = IMPLICIT_SUBJECT;}
        Value right = toValue(slots.get("value"));
        if (right == null) {return;}

        RelationId relation;
        MemberId   property = null;
        Filter     filter   = null;

        if (kind == AggregateKind.COUNT) {
            // COUNT uses count-things slot → ThingIntro
            ResolvedPhrase countPhrase = slots.get("count-things");
            if (countPhrase instanceof ResolvedPhrase.ThingIntro ti) {
                relation = ti.relation();
                if (ti.stateWord() != null) {
                    filter = stateFilterForType(ti.type(), ti.stateWord(), descriptor);
                }
            } else {
                return;
            }
        } else {
            // SUM/HIGHEST/LOWEST/AVERAGE use property slot → PropAccess with Nav
            ResolvedPhrase propPhrase = slots.get("property");
            if (propPhrase instanceof ResolvedPhrase.PropAccess pa
                && pa.thing() instanceof Thing.Nav nav) {
                relation = nav.relation();
                property = pa.property().memberId();
            } else {
                return;
            }
        }

        var aggregate = new Value.Aggregate(kind, owner, relation, property, filter, null);
        results.add(new Clause.Compare(aggregate, op, right));
    }


    // ── Helpers ──────────────────────────────────────────────────

    private static Value toValue(ResolvedPhrase phrase) {
        if (phrase == null) return null;
        return switch (phrase) {
            case ResolvedPhrase.PropAccess pa -> new Value.Prop(pa.thing(), pa.property().memberId());
            case ResolvedPhrase.LiteralValue lv -> lv.literal();
            case ResolvedPhrase.DateAccess da -> new Value.Prop(da.thing(), da.property().memberId());
            case ResolvedPhrase.AggregateAccess aa -> new Value.Aggregate(aa.kind(), aa.owner(), aa.relation(),
                    aa.property(), aa.filter(), aa.window());
            default -> null;
        };
    }

    private static Thing toThing(ResolvedPhrase phrase) {
        if (phrase == null) return null;
        return switch (phrase) {
            case ResolvedPhrase.ThingRef tr -> tr.thing();
            case ResolvedPhrase.PropAccess pa -> pa.thing(); // navigate to the owner
            default -> null;
        };
    }

    private static Filter stateFilter(ResolvedPhrase.ThingIntro ti, String stateWord,
                                       ModelDescriptor descriptor) {
        for (PropertyDescriptor pd : descriptor.propertiesOf(ti.type().name())) {
            if (pd.valueKind() == ValueKind.ENUM) {
                for (EnumValueDescriptor ev : pd.enumValues()) {
                    if (ev.word().equals(stateWord) || ev.aliases().contains(stateWord)) {
                        return new Filter(List.of(new EnumValueId(pd.memberId(), ev.javaConstant())));
                    }
                }
            }
        }
        return Filter.NONE;
    }

    private static Filter stateFilterForType(TypeDescriptor type, String stateWord,
                                              ModelDescriptor descriptor) {
        for (PropertyDescriptor pd : descriptor.propertiesOf(type.name())) {
            if (pd.valueKind() == ValueKind.ENUM) {
                for (EnumValueDescriptor ev : pd.enumValues()) {
                    if (ev.word().equals(stateWord) || ev.aliases().contains(stateWord)) {
                        return new Filter(List.of(new EnumValueId(pd.memberId(), ev.javaConstant())));
                    }
                }
            }
        }
        return Filter.NONE;
    }

    private static EnumValueId toEnumValueId(PropertyDescriptor pd, String word) {
        for (var ev : pd.enumValues()) {
            if (ev.word().equals(word) || ev.aliases().contains(word)) {
                return new EnumValueId(pd.memberId(), ev.javaConstant());
            }
        }
        return new EnumValueId(pd.memberId(), word.toUpperCase());
    }
}
