package io.casehub.rule.language;

import io.casehub.rule.language.api.ModelDescriptor;
import io.casehub.template.registry.TemplateDefinition;
import io.casehub.template.registry.TemplateNamespace;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Builds a {@link TemplateNamespace} containing all clause shapes from schema v2.1.
 * <p>
 * Each shape is a registered pattern with named variable slots. The checker
 * matches input against these patterns using the complete-match query,
 * then resolves each slot through the phrase resolver.
 * <p>
 * Shape keys identify the clause kind (GT, LT, EQ, HAS, etc.) and are used
 * by the {@link ClauseBinder} to know which tree node to build.
 * <p>
 * From spec §6: comparison, state, property access, navigation, possession
 * and counts, windowed possession, dates, selection, counts and aggregates,
 * arithmetic, same/different, change, negation.
 */
public final class ClauseShapes {

    private ClauseShapes() {}

    /**
     * Build the clause namespace for a model.
     *
     * @param descriptor the model descriptor
     * @param lexicon    the lexicon built from the descriptor
     * @return a namespace with all clause shapes registered
     */
    public static TemplateNamespace buildNamespace(ModelDescriptor descriptor, Lexicon lexicon) {
        var defs = new LinkedHashMap<String, TemplateDefinition>();

        // ── Comparison ──────────────────────────────────────────
        // "the invoice total is over $10,000"
        register(defs, "GT", "${property} is over ${value}");
        register(defs, "LT", "${property} is under ${value}");
        register(defs, "GE", "${property} is at least ${value}");
        register(defs, "LE", "${property} is at most ${value}");
        register(defs, "EQ", "${property} is ${value}");
        register(defs, "NE", "${property} is not ${value}");
        register(defs, "BETWEEN", "${property} is between ${low} and ${high}");

        // ── Possession and counts ───────────────────────────────
        // "the customer has an overdue invoice"
        register(defs, "HAS", "${owner} has ${thing}");
        register(defs, "HAS_NO", "${owner} has no ${things}");
        register(defs, "HAS_NO_OTHER", "${owner} has no other ${things}");
        register(defs, "HAS_GE", "${owner} has at least ${count-things}");
        register(defs, "HAS_LE", "${owner} has at most ${count-things}");
        register(defs, "HAS_EQ", "${owner} has exactly ${count-things}");

        // ── Windowed possession ─────────────────────────────────
        // "the customer has had no payment in 90 days"
        register(defs, "HAD_NO", "${owner} has had no ${things} in ${duration}");
        register(defs, "HAD_NO", "${owner} has had no ${things} in the last ${duration}");
        register(defs, "HAD", "${owner} has had a ${things} in ${duration}");
        register(defs, "HAD", "${owner} has had an ${things} in ${duration}");
        register(defs, "HAD", "${owner} has had a ${things} in the last ${duration}");

        // ── Anchored windowed possession ────────────────────────
        // "the account has had no login in the 10 minutes before the withdrawal"
        register(defs, "HAD_NO_ANCHORED", "${owner} has had no ${things} in the ${duration} before ${anchor}");
        register(defs, "HAD_NO_ANCHORED", "${owner} has had no ${things} within ${duration} of ${anchor}");
        register(defs, "HAD_ANCHORED", "${owner} has had a ${things} in the ${duration} before ${anchor}");
        register(defs, "HAD_ANCHORED", "${owner} has had an ${things} in the ${duration} before ${anchor}");
        register(defs, "HAD_ANCHORED", "${owner} has had a ${things} within ${duration} of ${anchor}");
        register(defs, "HAD_ANCHORED", "${owner} has had an ${things} within ${duration} of ${anchor}");

        // ── Existence ───────────────────────────────────────────
        register(defs, "EXISTS", "there is ${thing}");
        register(defs, "NOT_EXISTS", "there is no ${things}");

        // ── Date/time against now ───────────────────────────────
        // "the due date is more than 30 days ago"
        // Word-class normaliser turns "more than" → "over", so patterns use
        // the canonical form the input will have after normalisation.
        register(defs, "AGO_GT", "${date} is over ${duration} ago");
        register(defs, "WITHIN_LAST", "${date} is within the last ${duration}");
        register(defs, "WITHIN_NEXT", "${date} is within the next ${duration}");
        register(defs, "AWAY_GT", "${date} is over ${duration} away");

        // ── Date/time against another date ──────────────────────
        register(defs, "BEFORE", "${date} is before ${other-date}");
        register(defs, "AFTER", "${date} is after ${other-date}");
        register(defs, "ON_OR_BEFORE", "${date} is on or before ${other-date}");
        register(defs, "ON_OR_AFTER", "${date} is on or after ${other-date}");
        register(defs, "SAME_DAY", "${date} is on the same day as ${other-date}");

        // ── Date distance ───────────────────────────────────────
        register(defs, "WITHIN_OF", "${date} is within ${duration} of ${other-date}");
        register(defs, "WITHIN_AFTER", "${date} is within ${duration} after ${other-date}");
        register(defs, "WITHIN_BEFORE", "${date} is within ${duration} before ${other-date}");
        register(defs, "GT_AFTER", "${date} is over ${duration} after ${other-date}");
        register(defs, "GT_BEFORE", "${date} is over ${duration} before ${other-date}");

        // ── Same / different ────────────────────────────────────
        register(defs, "SAME", "${thing} and ${other-thing} have the same ${property}");
        register(defs, "DIFFERENT", "${thing} and ${other-thing} have different ${property}");

        // ── Change ──────────────────────────────────────────────
        // Tree only in sub-project 1 (no filter form)
        register(defs, "BECOMES", "${thing} becomes ${value}");
        register(defs, "DROPS_BELOW", "${property} drops below ${value}");
        register(defs, "DROPS_BELOW", "${property} falls below ${value}");
        register(defs, "RISES_ABOVE", "${property} rises above ${value}");

        // ── Aggregates ──────────────────────────────────────────
        register(defs, "COUNT_GT", "the number of ${count-things} of ${owner} is over ${value}");
        register(defs, "COUNT_LT", "the number of ${count-things} of ${owner} is under ${value}");
        register(defs, "COUNT_GE", "the number of ${count-things} of ${owner} is at least ${value}");
        register(defs, "COUNT_LE", "the number of ${count-things} of ${owner} is at most ${value}");

        register(defs, "SUM_GT", "the sum of the ${property} of ${owner} is over ${value}");
        register(defs, "SUM_LT", "the sum of the ${property} of ${owner} is under ${value}");
        register(defs, "SUM_GE", "the sum of the ${property} of ${owner} is at least ${value}");
        register(defs, "SUM_LE", "the sum of the ${property} of ${owner} is at most ${value}");

        register(defs, "HIGHEST_GT", "the highest ${property} of ${owner} is over ${value}");
        register(defs, "HIGHEST_LT", "the highest ${property} of ${owner} is under ${value}");
        register(defs, "HIGHEST_GE", "the highest ${property} of ${owner} is at least ${value}");
        register(defs, "HIGHEST_LE", "the highest ${property} of ${owner} is at most ${value}");

        register(defs, "LOWEST_GT", "the lowest ${property} of ${owner} is over ${value}");
        register(defs, "LOWEST_LT", "the lowest ${property} of ${owner} is under ${value}");
        register(defs, "LOWEST_GE", "the lowest ${property} of ${owner} is at least ${value}");
        register(defs, "LOWEST_LE", "the lowest ${property} of ${owner} is at most ${value}");

        register(defs, "AVERAGE_GT", "the average ${property} of ${owner} is over ${value}");
        register(defs, "AVERAGE_LT", "the average ${property} of ${owner} is under ${value}");
        register(defs, "AVERAGE_GE", "the average ${property} of ${owner} is at least ${value}");
        register(defs, "AVERAGE_LE", "the average ${property} of ${owner} is at most ${value}");

        // ── Name-typing ─────────────────────────────────────────
        // "Globex is a customer"
        for (var type : descriptor.allTypes()) {
            String key = "NAME_TYPE_" + type.name();
            register(defs, key, "${name} is a " + type.word());
            register(defs, key, "${name} is an " + type.word());
        }

        // ── Event clauses ───────────────────────────────────────
        // Model-specific event clauses are registered from the descriptor
        for (var type : descriptor.allTypes()) {
            if (type.isEvent()) {
                for (String clause : type.eventClauses()) {
                    register(defs, "EVENT_" + type.name().toUpperCase(), clause.toLowerCase());
                }
                // Generic form: "a <event> occurs"
                register(defs, "EVENT_OCCURS", "a " + type.word() + " occurs");
                register(defs, "EVENT_OCCURS", "an " + type.word() + " occurs");
            }
        }

        return new TemplateNamespace("rule-conditions", defs);
    }

    /**
     * The shape keys — the names the binder uses to know which tree node to build.
     */
    public static final List<String> SHAPE_KEYS = List.of(
            "GT", "LT", "GE", "LE", "EQ", "NE", "BETWEEN",
            "HAS", "HAS_NO", "HAS_NO_OTHER", "HAS_GE", "HAS_LE", "HAS_EQ",
            "HAD", "HAD_NO", "HAD_ANCHORED", "HAD_NO_ANCHORED",
            "EXISTS", "NOT_EXISTS",
            "AGO_GT", "WITHIN_LAST", "WITHIN_NEXT", "AWAY_GT",
            "BEFORE", "AFTER", "ON_OR_BEFORE", "ON_OR_AFTER", "SAME_DAY",
            "WITHIN_OF", "WITHIN_AFTER", "WITHIN_BEFORE", "GT_AFTER", "GT_BEFORE",
            "SAME", "DIFFERENT",
            "BECOMES", "DROPS_BELOW", "RISES_ABOVE",
            "EVENT_OCCURS",
            "COUNT_GT", "COUNT_LT", "COUNT_GE", "COUNT_LE",
            "SUM_GT", "SUM_LT", "SUM_GE", "SUM_LE",
            "HIGHEST_GT", "HIGHEST_LT", "HIGHEST_GE", "HIGHEST_LE",
            "LOWEST_GT", "LOWEST_LT", "LOWEST_GE", "LOWEST_LE",
            "AVERAGE_GT", "AVERAGE_LT", "AVERAGE_GE", "AVERAGE_LE"
    );

    private static void register(Map<String, TemplateDefinition> defs, String name, String pattern) {
        if (defs.containsKey(name)) {
            // Multiple patterns for the same shape — add to existing definition
            var existing = defs.get(name);
            var patterns = new ArrayList<>(existing.patterns());
            patterns.add(pattern);
            defs.put(name, new TemplateDefinition(name, patterns, Map.of()));
        } else {
            defs.put(name, new TemplateDefinition(name, List.of(pattern), Map.of()));
        }
    }
}
