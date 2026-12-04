package io.casehub.rule.language.prepass;

import io.casehub.rule.language.Lexicon;
import io.casehub.rule.language.api.ModelDescriptor;

import java.util.ArrayList;
import java.util.List;

public final class PrePassPipeline {

    private static final int MAX_CANDIDATES = 64;

    private final List<PrePassStage> stages;

    public PrePassPipeline(List<PrePassStage> stages) {
        this.stages = List.copyOf(stages);
    }

    public record PrePassResult(List<String> candidates, boolean capped, String cappedAtStage) {
        public PrePassResult {
            candidates = List.copyOf(candidates);
        }

        public static PrePassResult of(List<String> candidates) {
            return new PrePassResult(candidates, false, null);
        }

        public static PrePassResult capped(List<String> candidates, String stageName) {
            return new PrePassResult(candidates, true, stageName);
        }
    }

    public PrePassResult run(String input, Lexicon lexicon, ModelDescriptor model) {
        List<String> candidates = List.of(input);
        for (PrePassStage stage : stages) {
            List<String> next = new ArrayList<>();
            for (String candidate : candidates) {
                List<String> rewrites = stage.rewrite(candidate, lexicon, model);
                if (rewrites.isEmpty()) {
                    next.add(candidate);
                } else {
                    next.addAll(rewrites);
                }
                if (next.size() > MAX_CANDIDATES) {
                    return PrePassResult.capped(candidates, stage.name());
                }
            }
            candidates = next;
        }
        return PrePassResult.of(candidates);
    }

    public static PrePassPipeline defaultPipeline() {
        return new PrePassPipeline(List.of(
                new SplitStage(),
                new EqStage(),
                new RefStage(),
                new CtxStage(),
                new ClauseStage(),
                new FpStage(),
                new L1FixStage()
        ));
    }
}
