package io.casehub.rule.language.prepass;

import io.casehub.rule.language.Lexicon;
import io.casehub.rule.language.api.ModelDescriptor;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class L1FixStage implements PrePassStage {

    private static final Pattern NAME_AFTER_COMPARATOR = Pattern.compile(
            "\\b(is over|is under|is at least|is at most|exceeds|is more than|is less than)\\s+([A-Z][a-z]+(?:'s\\s+\\w+)?)");

    @Override
    public String name() { return "L1FIX"; }

    @Override
    public List<String> rewrite(String input, Lexicon lexicon, ModelDescriptor model) {
        Matcher m = NAME_AFTER_COMPARATOR.matcher(input);
        if (m.find()) {
            String nameCandidate = m.group(2).split("'s")[0];
            if (lexicon.isKnown(nameCandidate.toLowerCase())
                    || lexicon.isTypeWord(nameCandidate.toLowerCase())) {
                return List.of();
            }
            return List.of(input);
        }
        return List.of();
    }
}
