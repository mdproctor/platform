package io.casehub.rule.language;

import io.casehub.rule.language.api.MemberId;
import io.casehub.rule.language.api.ModelDescriptor;
import io.casehub.rule.language.api.RelationDescriptor;
import io.casehub.rule.language.api.RelationId;
import io.casehub.rule.language.api.TypeDescriptor;
import io.casehub.rule.language.api.tree.AggregateKind;
import io.casehub.rule.language.api.tree.Clause;
import io.casehub.rule.language.api.tree.DateOp;
import io.casehub.rule.language.api.tree.Quantity;
import io.casehub.rule.language.api.tree.Thing;
import io.casehub.rule.language.api.tree.Value;
import io.casehub.rule.language.api.tree.Window;

import java.time.Duration;
import java.util.Objects;

/**
 * Renders a clause tree back to its canonical schema-like English.
 * <p>
 * The canonical text is the form that the checker accepts directly —
 * rendering a tree and re-checking the result must produce the same tree.
 * <p>
 * Usage:
 * <pre>{@code
 * ModelDescriptor billing = new ReflectionModelProvider().build("billing", Customer.class);
 * Lexicon lexicon = LexiconBuilder.build(billing);
 * ClauseRenderer renderer = new ClauseRenderer(billing, lexicon);
 *
 * // Render a tree from a checked clause
 * ClauseResult result = ClauseChecker.forModel(billing)
 *         .check("the invoice total is over $10,000", billing.type("Invoice"));
 * if (result instanceof ClauseResult.Accepted a) {
 *     String canonical = renderer.render(a.tree());
 *     // canonical: "the invoice total is over $10,000"
 * }
 * }</pre>
 */
public final class ClauseRenderer {

    private final ModelDescriptor descriptor;
    private final Lexicon lexicon;

    public ClauseRenderer(ModelDescriptor descriptor, Lexicon lexicon) {
        this.descriptor = Objects.requireNonNull(descriptor, "descriptor");
        this.lexicon = Objects.requireNonNull(lexicon, "lexicon");
    }

    /**
     * Render a clause tree to its canonical English form.
     *
     * @param clause   the normalised clause tree
     * @param rootType the root type (used to render "the invoice", "the customer", etc.)
     * @return the canonical text
     */
    public String render(Clause clause, TypeDescriptor rootType) {
        this.currentRootType = rootType;
        return renderClause(clause);
    }

    /**
     * Render a clause tree to its canonical English form, using a default root word.
     * Prefer {@link #render(Clause, TypeDescriptor)} for round-trip accuracy.
     *
     * @param clause the normalised clause tree
     * @return the canonical text
     */
    public String render(Clause clause) {
        this.currentRootType = null;
        return renderClause(clause);
    }

    private TypeDescriptor currentRootType;

    private String renderClause(Clause clause) {
        return switch (clause) {
            case Clause.Compare c -> renderCompare(c);
            case Clause.Between b -> renderBetween(b);
            case Clause.State s -> renderState(s);
            case Clause.Exists e -> renderExists(e);
            case Clause.SameThing st -> renderSameThing(st);
            case Clause.DateRelation d -> renderDateRelation(d);
            case Clause.Change ch -> renderChange(ch);
            case Clause.Not n -> "not: " + renderClause(n.clause());
            case Clause.NameType nt -> nt.name() + " is a " + singularWordForType(nt.type());
        };
    }

    // ── Comparison ──────────────────────────────────────────────

    private String renderCompare(Clause.Compare c) {
        String left = renderValue(c.left());
        String right = renderValue(c.right());
        String op = switch (c.op()) {
            case GT -> "is over";
            case LT -> "is under";
            case GE -> "is at least";
            case LE -> "is at most";
            case EQ -> "is";
            case NE -> "is not";
        };
        return left + " " + op + " " + right;
    }

    private String renderBetween(Clause.Between b) {
        return renderValue(b.value()) + " is between " +
                renderValue(b.low()) + " and " + renderValue(b.high());
    }

    // ── State ───────────────────────────────────────────────────

    private String renderState(Clause.State s) {
        String thing = renderThing(s.thing());
        return thing + (s.negated() ? " is not " : " is ") + s.value().constant().toLowerCase();
    }

    // ── Existence / Possession ──────────────────────────────────

    private String renderExists(Clause.Exists e) {
        String owner = renderThing(e.owner());
        String targetWord = e.relation() != null
                ? pluralWordFor(findRelation(e.relation())) : "things";
        String filter = e.filter() != null && !e.filter().isEmpty()
                ? e.filter().values().get(0).constant().toLowerCase() + " " : "";
        String window = e.window() != null ? " in " + renderWindow(e.window()) : "";

        return switch (e.quantity()) {
            case Quantity.Some s -> owner + " has " + article(filter + singularWordFor(e.relation())) + window;
            case Quantity.None n -> owner + " has no " + filter + targetWord + window;
            case Quantity.AtLeast al -> owner + " has at least " + al.n() + " " + filter + targetWord + window;
            case Quantity.AtMost am -> owner + " has at most " + am.n() + " " + filter + targetWord + window;
            case Quantity.Exactly ex -> owner + " has exactly " + ex.n() + " " + filter + targetWord + window;
        };
    }

    // ── Same/different ──────────────────────────────────────────

    private String renderSameThing(Clause.SameThing st) {
        return renderThing(st.a()) + (st.negated() ? " is not " : " is ") + renderThing(st.b());
    }

    // ── Date ────────────────────────────────────────────────────

    private String renderDateRelation(Clause.DateRelation d) {
        String date = renderValue(d.date());
        if (d.other() == null) {
            // Against now
            String dur = renderDuration(d.duration());
            return switch (d.op()) {
                case MORE_THAN_AGO -> date + " is more than " + dur + " ago";
                case WITHIN_LAST -> date + " is within the last " + dur;
                case WITHIN_NEXT -> date + " is within the next " + dur;
                case MORE_THAN_AWAY -> date + " is more than " + dur + " away";
                default -> date + " " + renderDateOp(d.op()) + " now";
            };
        }
        String other = renderValue(d.other());
        if (d.duration() != null) {
            String dur = renderDuration(d.duration());
            return switch (d.op()) {
                case WITHIN_OF -> date + " is within " + dur + " of " + other;
                case WITHIN_AFTER -> date + " is within " + dur + " after " + other;
                case WITHIN_BEFORE -> date + " is within " + dur + " before " + other;
                case MORE_THAN_AFTER -> date + " is more than " + dur + " after " + other;
                case MORE_THAN_BEFORE -> date + " is more than " + dur + " before " + other;
                default -> date + " " + renderDateOp(d.op()) + " " + other;
            };
        }
        return date + " " + renderDateOp(d.op()) + " " + other;
    }

    private String renderDateOp(DateOp op) {
        return switch (op) {
            case BEFORE -> "is before";
            case AFTER -> "is after";
            case ON_OR_BEFORE -> "is on or before";
            case ON_OR_AFTER -> "is on or after";
            case SAME_DAY -> "is on the same day as";
            default -> op.name().toLowerCase().replace('_', ' ');
        };
    }

    // ── Change ──────────────────────────────────────────────────

    private String renderChange(Clause.Change ch) {
        String thing = renderThing(ch.thing());
        return switch (ch.kind()) {
            case BECOMES -> thing + " becomes " + (ch.limit() != null ? renderValue(ch.limit()) : "");
            case DROPS_BELOW -> renderProp(ch.thing(), ch.property()) + " drops below " + renderValue(ch.limit());
            case RISES_ABOVE -> renderProp(ch.thing(), ch.property()) + " rises above " + renderValue(ch.limit());
        };
    }

    // ── Thing rendering ─────────────────────────────────────────

    private String renderThing(Thing thing) {
        return switch (thing) {
            case Thing.Bound b -> "the " + rootWord();
            case Thing.Nav nav -> renderNav(nav);
            case Thing.Select sel -> renderSelect(sel);
            case Thing.Named n -> n.name();
        };
    }

    private String renderNav(Thing.Nav nav) {
        return "the " + singularWordFor(nav.relation()) + " of " + renderThing(nav.from());
    }

    private String renderSelect(Thing.Select sel) {
        String order = switch (sel.order().direction()) {
            case DESC -> sel.order().property().name().contains("date") ? "most recent" : "highest";
            case ASC -> sel.order().property().name().contains("date") ? "earliest" : "lowest";
        };
        String filter = sel.filter() != null && !sel.filter().isEmpty()
                ? sel.filter().values().get(0).constant().toLowerCase() + " " : "";
        return "the " + filter + singularWordFor(sel.relation()) + " of " +
                renderThing(sel.owner()) + " with the " + order + " " +
                propertyPhrase(sel.order().property());
    }

    // ── Value rendering ─────────────────────────────────────────

    private String renderValue(Value value) {
        return switch (value) {
            case Value.Literal lit -> lit.text();
            case Value.Prop prop -> renderProp(prop.thing(), prop.property());
            case Value.Aggregate agg -> renderAggregate(agg);
            case Value.Times times -> times.n() + " times " + renderValue(times.operand());
        };
    }

    private String renderProp(Thing thing, MemberId property) {
        return "the " + propertyPhrase(property) + " of " + renderThing(thing);
    }

    private String renderAggregate(Value.Aggregate agg) {
        String fn = switch (agg.kind()) {
            case COUNT -> "the number of";
            case SUM -> "the sum of the";
            case HIGHEST -> "the highest";
            case LOWEST -> "the lowest";
            case AVERAGE -> "the average";
        };
        String filter = agg.filter() != null && !agg.filter().isEmpty()
                        ? agg.filter().values().get(0).constant().toLowerCase() + " " : "";
        String owner  = " of " + renderThing(agg.owner());
        String window = agg.window() != null ? " in " + renderWindow(agg.window()) : "";

        if (agg.kind() == AggregateKind.COUNT) {
            String things = filter + pluralWordFor(findRelation(agg.relation()));
            return fn + " " + things + owner + window;
        }
        String things = filter + singularWordFor(agg.relation());
        String prop   = agg.property() != null ? " " + propertyPhrase(agg.property()) : "";
        return fn + " " + things + prop + owner + window;
    }

    // ── Helpers ─────────────────────────────────────────────────

    private String rootWord() {
        if (currentRootType != null) return currentRootType.word();
        return "thing";
    }

    private String singularWordFor(RelationId rel) {
        if (rel == null) return "thing";
        RelationDescriptor rd = findRelation(rel);
        if (rd == null) return rel.name();
        TypeDescriptor target = descriptor.type(rd.targetType());
        return target != null ? target.word() : rd.targetType().toLowerCase();
    }

    private String singularWordForType(io.casehub.rule.language.api.TypeId typeId) {
        if (typeId == null) {return "thing";}
        TypeDescriptor td = descriptor.type(typeId.name());
        return td != null ? td.word() : typeId.name().toLowerCase();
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
        return null;
    }

    private String pluralWordFor(RelationDescriptor rd) {
        if (rd == null) return "things";
        return pluralWordFor(rd.targetType());
    }

    private String pluralWordFor(String typeName) {
        TypeDescriptor td = descriptor.type(typeName);
        return td != null ? td.pluralWord() : typeName.toLowerCase() + "s";
    }

    private String propertyPhrase(MemberId property) {
        // Look up the property descriptor to get its words
        for (var type : descriptor.allTypes()) {
            for (var prop : descriptor.propertiesOf(type.name())) {
                if (prop.memberId().equals(property)) {
                    return String.join(" ", prop.words());
                }
            }
        }
        return property.name();
    }

    private String article(String noun) {
        if (noun.isEmpty()) return "a thing";
        char first = noun.charAt(0);
        String article = (first == 'a' || first == 'e' || first == 'i' ||
                first == 'o' || first == 'u') ? "an " : "a ";
        return article + noun;
    }

    private String renderDuration(Duration duration) {
        if (duration == null) return "";
        long days = duration.toDays();
        // Prefer the unit the original text used: years, then days (the most
        // common in rules), then weeks, months. Never pick "1 months" over "30 days".
        if (days > 0 && days % 365 == 0 && days / 365 > 0) return (days / 365) + " years";
        if (days > 0) return days + " days";
        long hours = duration.toHours();
        if (hours > 0) return hours + " hours";
        long minutes = duration.toMinutes();
        if (minutes > 0) return minutes + " minutes";
        return duration.toSeconds() + " seconds";
    }

    private String renderWindow(Window window) {
        String dur = renderDuration(window.duration());
        return switch (window.relation()) {
            case LAST -> dur;
            case BEFORE_ANCHOR -> "the " + dur + " before " + renderValue(window.anchor());
            case WITHIN_OF_ANCHOR -> dur + " of " + renderValue(window.anchor());
        };
    }
}
