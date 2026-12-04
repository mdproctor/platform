package io.casehub.rule.language;

import io.casehub.rule.language.api.EnumValueDescriptor;
import io.casehub.rule.language.api.ModelDescriptor;
import io.casehub.rule.language.api.PropertyDescriptor;
import io.casehub.rule.language.api.RelationDescriptor;
import io.casehub.rule.language.api.RelationId;
import io.casehub.rule.language.api.TypeDescriptor;
import io.casehub.rule.language.api.ValueKind;
import io.casehub.rule.language.api.tree.BindingId;
import io.casehub.rule.language.api.tree.Thing;
import io.casehub.rule.language.api.tree.Value;

import java.util.ArrayList;
import java.util.List;

/**
 * Resolves the text captured in a clause shape's slot against the data model.
 * <p>
 * The grammar for a slot is: {@code article? count? modifier* head label? chain}
 * where chain is an of-chain or possessive chain.
 * <p>
 * All parses are produced — the checker requires exactly one to survive
 * after type-checking. A slot with no parse means the shape does not match.
 * A slot with several parses means that text is ambiguous in that position.
 * <p>
 * From spec §5 step 4 and decisions D3, D5.
 */
public final class PhraseResolver {

    private PhraseResolver() {}

    private static final Thing IMPLICIT_SUBJECT = new Thing.Bound(new BindingId(0));

    private static RelationId toRelationId(RelationDescriptor rd) {
        return new RelationId(rd.memberId().owner(), rd.memberId().name());
    }

    /**
     * Resolve a slot's token text against the model, returning every surviving parse.
     *
     * @param tokens       the tokens captured in the slot
     * @param rootType     the root type of the clause (e.g. Invoice)
     * @param descriptor   the model descriptor
     * @param lexicon      the lexicon
     * @param slotRole     hint about what this slot expects: "property", "value", "owner",
     *                     "thing", "things", "date", "duration", "count-things", etc.
     * @return all surviving parses (empty if the text cannot be resolved)
     */
    public static List<ResolvedPhrase> resolve(List<String> tokens, String slotRole,
                                                TypeDescriptor rootType,
                                                ModelDescriptor descriptor, Lexicon lexicon) {
        if (tokens == null || tokens.isEmpty()) return List.of();

        List<ResolvedPhrase> results = new ArrayList<>();
        String text = String.join(" ", tokens);

        switch (slotRole) {
            case "property", "date" -> resolveProperty(tokens, rootType, descriptor, lexicon, results);
            case "value", "low", "high" -> resolveValue(tokens, rootType, descriptor, lexicon, results);
            case "name" -> resolveName(tokens, results);
            case "owner" -> resolveOwnerOrThing(tokens, rootType, descriptor, lexicon, results);
            case "thing" -> resolveThingIntro(tokens, rootType, descriptor, lexicon, results);
            case "things" -> resolveThings(tokens, rootType, descriptor, lexicon, results);
            case "count-things" -> resolveCountThings(tokens, rootType, descriptor, lexicon, results);
            case "duration" -> resolveDuration(tokens, results);
            case "other-date", "anchor" -> resolveProperty(tokens, rootType, descriptor, lexicon, results);
            case "other-thing" -> resolveOwnerOrThing(tokens, rootType, descriptor, lexicon, results);
            case "event" -> resolveEvent(tokens, rootType, descriptor, lexicon, results);
            default -> resolveAny(tokens, rootType, descriptor, lexicon, results);
        }

        return results;
    }

    // ── Property resolution ─────────────────────────────────────

    private static void resolveProperty(List<String> tokens, TypeDescriptor rootType,
                                         ModelDescriptor descriptor, Lexicon lexicon,
                                         List<ResolvedPhrase> results) {
        // Strip leading "the"
        List<String> t = stripArticle(tokens);

        // Try direct property on root: "total", "credit score"
        tryPropertyOnThing(t, IMPLICIT_SUBJECT, rootType, descriptor, lexicon, results);

        // Try type-word + property-word pattern: "invoice total" → total on Invoice
        // Strip leading type word(s) that match the root type or a related type
        if (results.isEmpty() && t.size() >= 2) {
            // Check if first word is the root type word
            if (t.get(0).equals(rootType.word())) {
                List<String> propOnly = t.subList(1, t.size());
                tryPropertyOnThing(propOnly, IMPLICIT_SUBJECT, rootType, descriptor, lexicon, results);
            }
            // Check if first word is a related type word
            if (results.isEmpty()) {
                for (RelationDescriptor rel : descriptor.relationsOf(rootType.name())) {
                    TypeDescriptor relType = descriptor.type(rel.targetType());
                    if (relType != null && t.get(0).equals(relType.word())) {
                        List<String> propOnly = t.subList(1, t.size());
                        Thing nav = new Thing.Nav(IMPLICIT_SUBJECT, toRelationId(rel));
                        tryPropertyOnThing(propOnly, nav, relType, descriptor, lexicon, results);
                    }
                }
            }
        }

        // Try possessive: "invoice's total" or "the customer's credit score"
        for (int i = 0; i < t.size() - 1; i++) {
            if ("'s".equals(t.get(i))) {
                List<String> ownerTokens = t.subList(0, i);
                List<String> propTokens = t.subList(i + 1, t.size());
                resolveChainedProperty(ownerTokens, propTokens, rootType, descriptor, lexicon, results);
            }
        }

        // Try of-chain: "the total of the invoice"
        for (int i = 1; i < t.size() - 1; i++) {
            if ("of".equals(t.get(i))) {
                List<String> propTokens = t.subList(0, i);
                List<String> ownerTokens = stripArticle(t.subList(i + 1, t.size()));
                resolveChainedProperty(ownerTokens, propTokens, rootType, descriptor, lexicon, results);
            }
        }

        // If nothing resolved as a property, try as a thing reference.
        // This handles "the invoice is overdue" where the EQ shape captures
        // "the invoice" in the property slot, but it's really the thing.
        if (results.isEmpty()) {
            resolveOwnerOrThing(tokens, rootType, descriptor, lexicon, results);
        }
    }

    private static void tryPropertyOnThing(List<String> tokens, Thing thing, TypeDescriptor ownerType,
                                            ModelDescriptor descriptor, Lexicon lexicon,
                                            List<ResolvedPhrase> results) {
        String phrase = String.join(" ", tokens);
        // Direct property match
        for (PropertyDescriptor pd : descriptor.propertiesOf(ownerType.name())) {
            String propPhrase = String.join(" ", pd.words());
            if (propPhrase.equals(phrase) || pd.javaName().equalsIgnoreCase(phrase)) {
                results.add(new ResolvedPhrase.PropAccess(thing, pd));
            }
        }
        // Single-word match against last word of multi-word property
        if (tokens.size() == 1) {
            for (PropertyDescriptor pd : descriptor.propertiesOf(ownerType.name())) {
                var words = pd.words();
                if (words.size() > 1 && words.get(words.size() - 1).equals(tokens.get(0))) {
                    // Only add if not already matched by full phrase
                    if (!results.stream().anyMatch(r -> r instanceof ResolvedPhrase.PropAccess pa
                            && pa.property().equals(pd))) {
                        results.add(new ResolvedPhrase.PropAccess(thing, pd));
                    }
                }
            }
        }
    }

    private static void resolveChainedProperty(List<String> ownerTokens, List<String> propTokens,
                                                TypeDescriptor rootType, ModelDescriptor descriptor,
                                                Lexicon lexicon, List<ResolvedPhrase> results) {
        // The owner is a navigation from root or the root itself
        String ownerPhrase = String.join(" ", stripArticle(ownerTokens));
        // Check if owner is the root type word
        if (ownerPhrase.equals(rootType.word()) || ownerPhrase.equals(rootType.pluralWord())) {
            tryPropertyOnThing(propTokens, IMPLICIT_SUBJECT, rootType, descriptor, lexicon, results);
            return;
        }
        // Check if owner is a related type
        for (RelationDescriptor rel : descriptor.relationsOf(rootType.name())) {
            TypeDescriptor relType = descriptor.type(rel.targetType());
            if (relType != null && (ownerPhrase.equals(relType.word()) || ownerPhrase.equals(relType.pluralWord()))) {
                Thing nav = new Thing.Nav(IMPLICIT_SUBJECT, toRelationId(rel));
                tryPropertyOnThing(propTokens, nav, relType, descriptor, lexicon, results);
            }
        }
    }

    // ── Value resolution ────────────────────────────────────────

    private static void resolveValue(List<String> tokens, TypeDescriptor rootType,
                                      ModelDescriptor descriptor, Lexicon lexicon,
                                      List<ResolvedPhrase> results) {
        String text = String.join(" ", tokens);

        // Try as a literal
        Value.Literal lit = ValueParser.parse(text);
        if (lit != null) {
            results.add(new ResolvedPhrase.LiteralValue(lit));
            return;
        }

        // Try as a state/enum word
        resolveStateWord(text, rootType, descriptor, results);

        // Try as a property reference (for property-vs-property comparisons)
        resolveProperty(tokens, rootType, descriptor, lexicon, results);

    }

    private static void resolveStateWord(String word, TypeDescriptor rootType,
                                          ModelDescriptor descriptor, List<ResolvedPhrase> results) {
        // Check all types reachable from the root: the root itself and its related types
        resolveStateWordOnType(word, rootType, descriptor, results);
        for (RelationDescriptor rel : descriptor.relationsOf(rootType.name())) {
            TypeDescriptor relType = descriptor.type(rel.targetType());
            if (relType != null) {
                resolveStateWordOnType(word, relType, descriptor, results);
            }
        }
    }

    private static void resolveStateWordOnType(String word, TypeDescriptor type,
                                                ModelDescriptor descriptor, List<ResolvedPhrase> results) {
        for (PropertyDescriptor pd : descriptor.propertiesOf(type.name())) {
            if (pd.valueKind() == ValueKind.ENUM) {
                for (EnumValueDescriptor ev : pd.enumValues()) {
                    if (ev.word().equals(word) || ev.aliases().contains(word)) {
                        // Avoid duplicates
                        boolean dup = results.stream().anyMatch(r ->
                                r instanceof ResolvedPhrase.StateWord sw && sw.property().equals(pd) && sw.word().equals(word));
                        if (!dup) results.add(new ResolvedPhrase.StateWord(word, pd));
                    }
                }
            }
        }
    }

    // ── Thing resolution ────────────────────────────────────────

    private static void resolveOwnerOrThing(List<String> tokens, TypeDescriptor rootType,
                                             ModelDescriptor descriptor, Lexicon lexicon,
                                             List<ResolvedPhrase> results) {
        List<String> t = stripArticle(tokens);
        String phrase = String.join(" ", t);

        // "the invoice" → ThingRef to root if same type
        if (phrase.equals(rootType.word())) {
            results.add(new ResolvedPhrase.ThingRef(rootType, IMPLICIT_SUBJECT));
            return;
        }

        // Check navigable types
        for (RelationDescriptor rel : descriptor.relationsOf(rootType.name())) {
            TypeDescriptor relType = descriptor.type(rel.targetType());
            if (relType != null && phrase.equals(relType.word())) {
                results.add(new ResolvedPhrase.ThingRef(relType, new Thing.Nav(IMPLICIT_SUBJECT, toRelationId(rel))));
            }
        }
    }

    private static void resolveThingIntro(List<String> tokens, TypeDescriptor rootType,
                                           ModelDescriptor descriptor, Lexicon lexicon,
                                           List<ResolvedPhrase> results) {
        List<String> t = new ArrayList<>(tokens);
        // Strip leading article
        String article = null;
        if (!t.isEmpty() && (t.get(0).equals("a") || t.get(0).equals("an"))) {
            article = t.remove(0);
        }

        if (t.isEmpty()) return;

        // Check for state word as modifier: "an overdue invoice"
        String stateWord = null;
        if (t.size() >= 2) {
            String candidate = t.get(0);
            // Check if it's a state word of any related type
            for (RelationDescriptor rel : descriptor.relationsOf(rootType.name())) {
                TypeDescriptor relType = descriptor.type(rel.targetType());
                if (relType != null) {
                    for (PropertyDescriptor pd : descriptor.propertiesOf(relType.name())) {
                        if (pd.valueKind() == ValueKind.ENUM) {
                            for (EnumValueDescriptor ev : pd.enumValues()) {
                                if (ev.word().equals(candidate)) {
                                    stateWord = candidate;
                                }
                            }
                        }
                    }
                }
            }
            if (stateWord != null) {
                t.remove(0);
            }
        }

        String phrase = String.join(" ", t);

        // Find matching type through relations
        for (RelationDescriptor rel : descriptor.relationsOf(rootType.name())) {
            TypeDescriptor relType = descriptor.type(rel.targetType());
            if (relType != null && (phrase.equals(relType.word()) || phrase.equals(relType.pluralWord()))) {
                results.add(new ResolvedPhrase.ThingIntro(relType, stateWord, toRelationId(rel)));
            }
        }
    }

    private static void resolveThings(List<String> tokens, TypeDescriptor rootType,
                                       ModelDescriptor descriptor, Lexicon lexicon,
                                       List<ResolvedPhrase> results) {
        // "things" slot: plural type word with optional state modifier
        // e.g. "overdue invoices", "pending invoices", "invoices"
        List<String> t = new ArrayList<>(tokens);

        String stateWord = null;
        if (t.size() >= 2) {
            // Check if first token is a state word
            String candidate = t.get(0);
            for (RelationDescriptor rel : descriptor.relationsOf(rootType.name())) {
                TypeDescriptor relType = descriptor.type(rel.targetType());
                if (relType != null) {
                    for (PropertyDescriptor pd : descriptor.propertiesOf(relType.name())) {
                        if (pd.valueKind() == ValueKind.ENUM) {
                            for (EnumValueDescriptor ev : pd.enumValues()) {
                                if (ev.word().equals(candidate)) stateWord = candidate;
                            }
                        }
                    }
                }
            }
            if (stateWord != null) t.remove(0);
        }

        String phrase = String.join(" ", t);

        for (RelationDescriptor rel : descriptor.relationsOf(rootType.name())) {
            TypeDescriptor relType = descriptor.type(rel.targetType());
            if (relType != null && (phrase.equals(relType.word()) || phrase.equals(relType.pluralWord()))) {
                results.add(new ResolvedPhrase.ThingIntro(relType, stateWord, toRelationId(rel)));
            }
        }
    }

    private static void resolveCountThings(List<String> tokens, TypeDescriptor rootType,
                                           ModelDescriptor descriptor, Lexicon lexicon,
                                           List<ResolvedPhrase> results) {
        // "count-things" slot: "3 overdue invoices" → count=3, stateWord=overdue, type=Invoice
        // Also handles no-number case for aggregates: "overdue invoices" → ThingIntro
        if (tokens.isEmpty()) {return;}

        // First token should be a number for possession counts (HAS_GE etc.)
        Value.Literal countLit = ValueParser.parse(tokens.get(0));
        if (countLit != null && countLit.value() instanceof Number) {
            int count = ((Number) countLit.value()).intValue();

            // Remaining tokens are the things with optional state modifier
            List<String>         rest         = tokens.subList(1, tokens.size());
            List<ResolvedPhrase> thingResults = new ArrayList<>();
            resolveThings(rest, rootType, descriptor, lexicon, thingResults);

            for (ResolvedPhrase rp : thingResults) {
                if (rp instanceof ResolvedPhrase.ThingIntro ti) {
                    results.add(new ResolvedPhrase.CountThings(count, ti.type(), ti.stateWord(), ti.relation()));
                }
            }
        } else {
            // No leading number — resolve as things for aggregate shapes (COUNT_GT etc.)
            resolveThings(tokens, rootType, descriptor, lexicon, results);
        }
    }

    // ── Duration ────────────────────────────────────────────────

    private static void resolveDuration(List<String> tokens, List<ResolvedPhrase> results) {
        String text = String.join(" ", tokens);
        Value.Literal lit = ValueParser.parse(text);
        if (lit != null && lit.value() instanceof java.time.Duration d) {
            results.add(new ResolvedPhrase.DurationValue(d, text));
        }
    }

    private static void resolveName(List<String> tokens, List<ResolvedPhrase> results) {
        String text = String.join(" ", tokens);
        if (!text.isEmpty()) {
            results.add(new ResolvedPhrase.LiteralValue(
                    new io.casehub.rule.language.api.tree.Value.Literal(text, text, null)));
        }
    }


    // ── Event ───────────────────────────────────────────────────

    private static void resolveEvent(List<String> tokens, TypeDescriptor rootType,
                                      ModelDescriptor descriptor, Lexicon lexicon,
                                      List<ResolvedPhrase> results) {
        List<String> t = stripArticle(tokens);
        String phrase = String.join(" ", t);
        for (var type : descriptor.allTypes()) {
            if (type.isEvent() && (phrase.equals(type.word()) || phrase.equals(type.pluralWord()))) {
                results.add(new ResolvedPhrase.ThingRef(type, IMPLICIT_SUBJECT));
            }
        }
    }

    // ── Fallback ────────────────────────────────────────────────

    private static void resolveAny(List<String> tokens, TypeDescriptor rootType,
                                    ModelDescriptor descriptor, Lexicon lexicon,
                                    List<ResolvedPhrase> results) {
        // Try as property first, then value, then thing
        resolveProperty(tokens, rootType, descriptor, lexicon, results);
        if (results.isEmpty()) {
            resolveValue(tokens, rootType, descriptor, lexicon, results);
        }
        if (results.isEmpty()) {
            resolveOwnerOrThing(tokens, rootType, descriptor, lexicon, results);
        }
    }

    // ── Helpers ──────────────────────────────────────────────────

    private static List<String> stripArticle(List<String> tokens) {
        if (!tokens.isEmpty() && (tokens.get(0).equals("the") || tokens.get(0).equals("a") || tokens.get(0).equals("an"))) {
            return tokens.subList(1, tokens.size());
        }
        return tokens;
    }
}
