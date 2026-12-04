package io.casehub.rule.language.matching;

import io.casehub.rule.language.ClauseChecker;
import io.casehub.rule.language.Lexicon;
import io.casehub.rule.language.api.*;
import io.casehub.rule.language.api.tree.Clause;
import io.casehub.rule.language.api.tree.TreeNormaliser;
import io.casehub.rule.language.assembler.Assembler;
import io.casehub.rule.language.prepass.PrePassPipeline;
import io.casehub.rule.language.verification.VerificationPipeline;

import java.util.*;

public final class StatementMatcher {

    private final ClauseChecker clauseChecker;
    private final ItemChecker itemChecker;
    private final PrePassPipeline prePassPipeline;
    private final Assembler assembler;
    private final Lexicon lexicon;
    private final ModelDescriptor model;
    private final TierConfig tierConfig;
    private final AdmissionStore admissionStore;

    public StatementMatcher(ClauseChecker clauseChecker, Lexicon lexicon,
                            ModelDescriptor model, TierConfig tierConfig,
                            AdmissionStore admissionStore) {
        this.clauseChecker = clauseChecker;
        this.itemChecker = new ItemChecker(clauseChecker);
        this.prePassPipeline = PrePassPipeline.defaultPipeline();
        this.assembler = new Assembler(clauseChecker);
        this.lexicon = lexicon;
        this.model = model;
        this.tierConfig = tierConfig;
        this.admissionStore = admissionStore;
    }

    public MatchResult match(String text, TypeId rootType, String namespace) {
        // 1. Admission lookup
        if (admissionStore != null) {
            var entry = admissionStore.lookup(text.toLowerCase(), "default", namespace);
            if (entry.isPresent()) {
                var e = entry.get();
                var verResult = VerificationPipeline.verify(
                        e.tree(), text, lexicon, model, List.of(), rootType);
                if (verResult.passed()) {
                    return new MatchResult.Accepted(e.tree(), e.canonicalKey(),
                            e.kind(), MatchResult.TierSource.ADMITTED, verResult);
                }
                admissionStore.invalidate(text.toLowerCase(), "default", namespace);
            }
        }

        // 2. Run tiers with short-circuit
        TierConfig.Tier maxTier = tierConfig.tierFor(namespace);
        TypeDescriptor rootTypeDesc = model.type(rootType.name());
        if (rootTypeDesc == null) {
            return new MatchResult.Unmatched(new MatchDiagnostic(List.of()));
        }

        MatchResult bestResult = null;

        // Strict tier
        ClauseResult strict = clauseChecker.check(text, rootTypeDesc, false);
        MatchResult strictResult = toMatchResult(strict, MatchResult.TierSource.STRICT);
        if (strictResult instanceof MatchResult.Accepted) {
            return verify(strictResult, rootType);
        }
        bestResult = betterResult(bestResult, strictResult);

        // Schema tier (if configured)
        if (maxTier == TierConfig.Tier.SCHEMA || maxTier == TierConfig.Tier.FLEXIBLE) {
            var prePassResult = prePassPipeline.run(text, lexicon, model);
            for (String candidate : prePassResult.candidates()) {
                ClauseResult schema = clauseChecker.check(candidate, rootTypeDesc, false);
                MatchResult schemaResult = toMatchResult(schema, MatchResult.TierSource.SCHEMA);
                if (schemaResult instanceof MatchResult.Accepted) {
                    return verify(schemaResult, rootType);
                }
                bestResult = betterResult(bestResult, schemaResult);
            }
        }

        // Flexible tier (if configured)
        if (maxTier == TierConfig.Tier.FLEXIBLE) {
            ClauseResult flexible = assembler.assemble(text, rootTypeDesc, lexicon, model);
            MatchResult flexResult = toMatchResult(flexible, MatchResult.TierSource.FLEXIBLE);
            if (flexResult instanceof MatchResult.Accepted) {
                return verify(flexResult, rootType);
            }
            bestResult = betterResult(bestResult, flexResult);
        }

        // No tier matched
        if (bestResult != null) return bestResult;
        return new MatchResult.Unmatched(new MatchDiagnostic(List.of()));
    }

    private MatchResult verify(MatchResult result, TypeId rootType) {
        if (result instanceof MatchResult.Accepted a) {
            var verResult = VerificationPipeline.verify(
                    a.tree(), a.canonicalText(), lexicon, model, List.of(), rootType);
            if (verResult.passed()) return a;
            return new MatchResult.Rejected(a.tree(), verResult.failures(), a.source());
        }
        return result;
    }

    private static MatchResult toMatchResult(ClauseResult cr, MatchResult.TierSource source) {
        return switch (cr) {
            case ClauseResult.Accepted a -> new MatchResult.Accepted(
                    a.tree(), a.canonicalText(), a.kind(), source, null);
            case ClauseResult.Ambiguous a -> new MatchResult.Ambiguous(
                    a.readings(), a.readingTexts(), source);
            case ClauseResult.Rejected r -> new MatchResult.Unmatched(
                    new MatchDiagnostic(List.of()));
        };
    }

    private static MatchResult betterResult(MatchResult current, MatchResult candidate) {
        if (current == null) return candidate;
        if (candidate instanceof MatchResult.Ambiguous) return candidate;
        return current;
    }
}
