package io.casehub.rule.language.prepass;

import io.casehub.rule.language.Lexicon;
import io.casehub.rule.language.api.ModelDescriptor;

import java.util.List;

public final class CtxStage implements PrePassStage {

    @Override
    public String name() { return "CTX"; }

    @Override
    public List<String> rewrite(String input, Lexicon lexicon, ModelDescriptor model) {
        // Back-reference binding: resolves "the <type>" references to things
        // introduced earlier by "a"/"an". Within a single clause (same-line).
        // This stage is a placeholder — full back-reference resolution requires
        // multi-line item context from ItemChecker (Task 9).
        return List.of();
    }
}
