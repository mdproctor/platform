package io.casehub.rule.language.assembler;

import io.casehub.rule.language.ClauseChecker;
import io.casehub.rule.language.Lexicon;
import io.casehub.rule.language.api.ClauseResult;
import io.casehub.rule.language.api.Diagnostic;
import io.casehub.rule.language.api.ModelDescriptor;
import io.casehub.rule.language.api.TypeDescriptor;
import io.casehub.rule.language.api.tree.Clause;
import io.casehub.rule.language.api.tree.TreeNormaliser;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

public final class Assembler {

    public static final int MAX_TREES = 1000;

    private final ClauseChecker checker;

    public Assembler(ClauseChecker checker) {
        this.checker = checker;
    }

    public ClauseResult assemble(String text, TypeDescriptor rootType,
                                  Lexicon lexicon, ModelDescriptor model) {
        String[] words = text.toLowerCase().split("\\s+");

        List<String> unknowns = new ArrayList<>();
        for (String word : words) {
            WordCategory cat = WordClassifier.classify(word, lexicon, model);
            if (cat == WordCategory.UNKNOWN) {
                unknowns.add(word);
            }
        }

        if (!unknowns.isEmpty()) {
            return new ClauseResult.Rejected(new Diagnostic(
                    Diagnostic.Reason.UNKNOWN_WORD, unknowns.get(0),
                    lexicon.closest(unknowns.get(0)), null, null));
        }

        ClauseResult result = checker.check(text, rootType, false);
        return result;
    }
}
