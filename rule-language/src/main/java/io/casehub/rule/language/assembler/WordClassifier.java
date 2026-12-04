package io.casehub.rule.language.assembler;

import io.casehub.rule.language.Lexicon;
import io.casehub.rule.language.api.ModelDescriptor;

import java.util.Set;

public final class WordClassifier {

    private static final Set<String> CRITICAL_WORDS = Set.of(
            "not", "no", "never", "none", "without",
            "over", "under", "at", "least", "most", "exactly", "between",
            "before", "after", "within", "ago",
            "drops", "falls", "rises", "becomes",
            "same", "different"
    );

    private static final Set<String> GLUE_WORDS = Set.of(
            "the", "a", "an", "is", "are", "has", "have", "had",
            "of", "than", "to", "its", "their", "with", "that", "which",
            "in", "on", "for", "was", "and", "or", "other"
    );

    private WordClassifier() {}

    public static WordCategory classify(String word, Lexicon lexicon, ModelDescriptor model) {
        String lower = word.toLowerCase();

        if (GLUE_WORDS.contains(lower)) return WordCategory.GLUE;
        if (CRITICAL_WORDS.contains(lower)) return WordCategory.CRITICAL;
        if (lexicon.isTypeWord(lower)) return WordCategory.MODEL;
        if (lexicon.isPropertyPhrase(lower)) return WordCategory.MODEL;
        if (lexicon.isEnumValue(lower)) return WordCategory.MODEL;

        if (isLiteral(word)) return WordCategory.LITERAL;

        return WordCategory.UNKNOWN;
    }

    private static boolean isLiteral(String word) {
        if (word.startsWith("$") || word.startsWith("£") || word.startsWith("€")) {
            return word.length() > 1;
        }
        try {
            Double.parseDouble(word.replace(",", ""));
            return true;
        } catch (NumberFormatException e) {
            return false;
        }
    }
}
