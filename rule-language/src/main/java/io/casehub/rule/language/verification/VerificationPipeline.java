package io.casehub.rule.language.verification;

import io.casehub.rule.language.Lexicon;
import io.casehub.rule.language.api.MatchResult.VerificationFailure;
import io.casehub.rule.language.api.MatchResult.VerificationResult;
import io.casehub.rule.language.api.ModelDescriptor;
import io.casehub.rule.language.api.TypeId;
import io.casehub.rule.language.api.tree.Clause;

import java.util.ArrayList;
import java.util.List;

public final class VerificationPipeline {

    private VerificationPipeline() {}

    public static VerificationResult verify(Clause tree, String originalText,
                                             Lexicon lexicon, ModelDescriptor model,
                                             List<Clause> itemContext, TypeId rootType) {
        List<VerificationFailure> failures = new ArrayList<>();
        failures.addAll(TreeConservationCheck.check(tree, originalText, lexicon));
        failures.addAll(ConstructionRules.check(tree, model));
        failures.addAll(NoInventedThingsCheck.check(tree, itemContext, model, rootType));

        List<Clause> allTrees = new ArrayList<>();
        if (itemContext != null) allTrees.addAll(itemContext);
        allTrees.add(tree);
        failures.addAll(ConsistencyCheck.check(allTrees, model));

        return failures.isEmpty()
                ? VerificationResult.allPassed()
                : VerificationResult.failed(failures);
    }
}
