package io.casehub.rule.language.prepass;

import io.casehub.rule.language.Lexicon;
import io.casehub.rule.language.api.ModelDescriptor;

import java.util.List;

public interface PrePassStage {
    String name();

    List<String> rewrite(String input, Lexicon lexicon, ModelDescriptor model);
}
