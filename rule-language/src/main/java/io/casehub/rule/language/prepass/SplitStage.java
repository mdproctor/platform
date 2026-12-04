package io.casehub.rule.language.prepass;

import io.casehub.rule.language.Lexicon;
import io.casehub.rule.language.api.ModelDescriptor;

import java.util.ArrayList;
import java.util.List;

public final class SplitStage implements PrePassStage {

    @Override
    public String name() { return "SPLIT"; }

    @Override
    public List<String> rewrite(String input, Lexicon lexicon, ModelDescriptor model) {
        List<String> parts = new ArrayList<>();
        for (String segment : input.split(";")) {
            String trimmed = segment.trim();
            if (!trimmed.isEmpty()) {
                parts.add(trimmed);
            }
        }
        if (parts.size() <= 1) return List.of();
        return parts;
    }
}
