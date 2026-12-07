package io.casehub.template.registry.nlp.svo;

import io.casehub.platform.api.nlp.NormalisedText;
import io.casehub.platform.api.nlp.TextNormaliser;

import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

public final class LemmatisedKeywordFilter {

    private static final Pattern VAR_PATTERN      = Pattern.compile("\\$\\{[^}]+}");
    private static final Pattern OPTIONAL_SEGMENT = Pattern.compile("\\[[^\\]]*\\]");

    private LemmatisedKeywordFilter() {}

    public static Set<String> extract(String template, TextNormaliser normaliser,
                                      Set<String> stopWords) {
        String stripped = OPTIONAL_SEGMENT.matcher(template).replaceAll(" ");
        stripped = VAR_PATTERN.matcher(stripped).replaceAll(" ");
        String cleaned = stripped.trim();
        if (cleaned.isEmpty()) {
            return Set.of();
        }

        NormalisedText normalised = normaliser.normalise(cleaned);
        Set<String>    keywords   = new LinkedHashSet<>();
        for (String word : normalised.canonical().split("\\s+")) {
            if (!word.isBlank() && !stopWords.contains(word)) {
                keywords.add(word);
            }
        }
        return Set.copyOf(keywords);
    }

    public static double affinity(Set<String> keywords, NormalisedText normalised) {
        if (keywords.isEmpty()) {return 0.0;}
        Set<String> inputWords = wordsFrom(normalised.canonical());
        long        matches    = keywords.stream().filter(inputWords::contains).count();
        return (double) matches / keywords.size();
    }

    public static double affinity(Set<String> keywords, NormalisedText normalised,
                                  Map<String, Set<String>> synonyms) {
        if (keywords.isEmpty()) {return 0.0;}
        Set<String> inputWords = wordsFrom(normalised.canonical());
        long        matches    = 0;
        for (String keyword : keywords) {
            if (inputWords.contains(keyword)) {
                matches++;
            } else {
                Set<String> syns = synonyms.get(keyword);
                if (syns != null) {
                    for (String syn : syns) {
                        if (inputWords.contains(syn)) {
                            matches++;
                            break;
                        }
                    }
                }
            }
        }
        return (double) matches / keywords.size();
    }

    private static Set<String> wordsFrom(String canonical) {
        Set<String> words = new LinkedHashSet<>();
        for (String word : canonical.split("\\s+")) {
            if (!word.isBlank()) {
                words.add(word);
            }
        }
        return words;
    }
}
