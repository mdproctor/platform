package io.casehub.platform.nlp.intent;

import io.casehub.platform.api.nlp.AtomicIntent;
import io.casehub.platform.api.nlp.ConfidenceScore;
import io.casehub.platform.api.nlp.IntentNormaliser;
import io.casehub.platform.api.nlp.IntentResolution;
import io.casehub.template.registry.CandidateOutcome;
import io.casehub.template.registry.CandidateTrace;
import io.casehub.template.registry.MatchTrace;
import io.casehub.template.registry.MatchTraceResult;
import io.casehub.template.registry.TemplateMatch;
import io.casehub.template.registry.UnifiedTemplateRegistry;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

@ApplicationScoped
public class TemplateBackedIntentNormaliser implements IntentNormaliser {

    private static final double DEFAULT_AMBIGUITY_MARGIN = 0.1;
    private static final Set<CandidateOutcome> SUCCESSFUL_OUTCOMES = Set.of(
            CandidateOutcome.MATCHED,
            CandidateOutcome.ADAPTIVE_MATCHED,
            CandidateOutcome.EMBEDDING_RESCUED);

    private final UnifiedTemplateRegistry registry;
    private final double ambiguityMargin;
    private final double autoThreshold;
    private final double confirmThreshold;

    @Inject
    public TemplateBackedIntentNormaliser(final UnifiedTemplateRegistry registry) {
        this(registry, DEFAULT_AMBIGUITY_MARGIN, 0.95, 0.80);
    }

    TemplateBackedIntentNormaliser(final UnifiedTemplateRegistry registry,
                                   final double ambiguityMargin,
                                   final double autoThreshold,
                                   final double confirmThreshold) {
        this.registry         = Objects.requireNonNull(registry, "registry");
        this.ambiguityMargin  = ambiguityMargin;
        this.autoThreshold    = autoThreshold;
        this.confirmThreshold = confirmThreshold;
    }

    @Override
    public IntentResolution resolve(final String text, final String namespace) {
        MatchTraceResult traceResult = registry.matchWithTrace(namespace, text);
        TemplateMatch result = traceResult.result();

        return switch (result) {
            case TemplateMatch.Matched m -> resolveMatched(m, traceResult.trace(), namespace);
            case TemplateMatch.NearMiss n -> new IntentResolution.Unresolved(text);
            case TemplateMatch.Unmatched u -> new IntentResolution.OutOfScope(text,
                    "no matching intent in namespace '" + namespace + "'");
        };
    }

    private IntentResolution resolveMatched(final TemplateMatch.Matched best,
                                             final MatchTrace trace,
                                             final String namespace) {
        List<CandidateTrace> competing = trace.candidates().stream()
                .filter(c -> SUCCESSFUL_OUTCOMES.contains(c.outcome()))
                .filter(c -> c.score() > 0)
                .filter(c -> c.score() >= best.score() - ambiguityMargin)
                .toList();

        if (competing.size() <= 1) {
            return new IntentResolution.Resolved(
                    toIntent(best.templateName(), namespace, best.fields().keySet()),
                    ConfidenceScore.of(best.score(), autoThreshold, confirmThreshold),
                    best.fields());
        }

        List<IntentResolution.Resolved> candidates = competing.stream()
                .map(c -> new IntentResolution.Resolved(
                        toIntent(c.templateName(), namespace, Set.of()),
                        ConfidenceScore.of(c.score(), autoThreshold, confirmThreshold),
                        Map.of()))
                .toList();

        return new IntentResolution.Ambiguous(candidates);
    }

    private static AtomicIntent toIntent(final String templateName,
                                          final String namespace,
                                          final Set<String> parameters) {
        return new AtomicIntent(templateName, namespace, parameters);
    }
}
