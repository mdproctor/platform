package io.casehub.rule.language.prepass;

import io.casehub.rule.language.Lexicon;
import io.casehub.rule.language.api.ModelDescriptor;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class ClauseStage implements PrePassStage {

    private static final Pattern AND_SPLIT = Pattern.compile(
            "\\b(and|,\\s*and)\\b(?=\\s+(?:the|a|an|its|their)\\s)",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern WITH_PHRASE = Pattern.compile(
            "\\bwith\\s+(a|an|the)\\s+",
            Pattern.CASE_INSENSITIVE);

    @Override
    public String name() { return "CLAUSE"; }

    @Override
    public List<String> rewrite(String input, Lexicon lexicon, ModelDescriptor model) {
        List<String> results = new ArrayList<>();

        // Try coordination splitting: "X and the Y" → "X", "the Y"
        Matcher andMatcher = AND_SPLIT.matcher(input);
        if (andMatcher.find()) {
            String before = input.substring(0, andMatcher.start()).trim();
            String after = input.substring(andMatcher.end()).trim();
            if (!before.isEmpty() && !after.isEmpty()) {
                results.add(before);
                results.add(after);
                return results;
            }
        }

        // Try "with" phrase detachment: "the customer with a low credit score"
        // → "the customer", "the customer has a low credit score"
        Matcher withMatcher = WITH_PHRASE.matcher(input);
        if (withMatcher.find()) {
            String before = input.substring(0, withMatcher.start()).trim();
            String after = input.substring(withMatcher.start()).trim();
            if (!before.isEmpty()) {
                String expanded = before + " has " + after.substring(after.indexOf(' ') + 1);
                results.add(before);
                results.add(expanded);
                return results;
            }
        }

        return List.of();
    }
}
