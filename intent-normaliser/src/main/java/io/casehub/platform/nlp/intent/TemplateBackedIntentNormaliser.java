package io.casehub.platform.nlp.intent;

import io.casehub.platform.api.nlp.AtomicIntent;
import io.casehub.platform.api.nlp.CalibrationState;
import io.casehub.platform.api.nlp.CalibrationStore;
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
import java.util.Set;

@ApplicationScoped
public class TemplateBackedIntentNormaliser implements IntentNormaliser {

    private static final double                DEFAULT_AMBIGUITY_MARGIN = 0.1;
    private static final Set<CandidateOutcome> SUCCESSFUL_OUTCOMES      = Set.of(
            CandidateOutcome.MATCHED,
            CandidateOutcome.ADAPTIVE_MATCHED,
            CandidateOutcome.EMBEDDING_RESCUED);

    private final UnifiedTemplateRegistry                              registry;
    private final double                                               ambiguityMargin;
    private final CalibrationStore                                     calibrationStore;
    private final io.casehub.platform.api.nlp.PolitenessTextNormaliser politenessNormaliser;
    private final io.casehub.platform.api.nlp.PolitenessPenaltyPolicy  penaltyPolicy;
    private final io.casehub.platform.api.nlp.VariationCorpusRegistry  corpusRegistry;
    private final IntentMetrics                                        metrics;

    @Inject
    public TemplateBackedIntentNormaliser(final UnifiedTemplateRegistry registry,
                                          final CalibrationStore calibrationStore,
                                          final io.casehub.platform.api.nlp.VariationCorpusRegistry corpusRegistry,
                                          final IntentMetrics metrics,
                                          final jakarta.enterprise.inject.Instance<io.casehub.platform.api.nlp.PolitenessTextNormaliser> politeness) {
        this(registry, DEFAULT_AMBIGUITY_MARGIN, calibrationStore,
             politeness.isResolvable() ? politeness.get() : null,
             io.casehub.platform.api.nlp.PolitenessPenaltyPolicy.defaults(),
             corpusRegistry, metrics);
    }

    TemplateBackedIntentNormaliser(final UnifiedTemplateRegistry registry,
                                   final CalibrationStore calibrationStore,
                                   final IntentMetrics metrics) {
        this(registry, DEFAULT_AMBIGUITY_MARGIN, calibrationStore, null,
             io.casehub.platform.api.nlp.PolitenessPenaltyPolicy.defaults(),
             noOpCorpusRegistry(), metrics);
    }

    TemplateBackedIntentNormaliser(final UnifiedTemplateRegistry registry,
                                   final CalibrationStore calibrationStore,
                                   final io.casehub.platform.api.nlp.VariationCorpusRegistry corpusRegistry,
                                   final IntentMetrics metrics) {
        this(registry, DEFAULT_AMBIGUITY_MARGIN, calibrationStore, null,
             io.casehub.platform.api.nlp.PolitenessPenaltyPolicy.defaults(),
             corpusRegistry, metrics);
    }

    TemplateBackedIntentNormaliser(final UnifiedTemplateRegistry registry,
                                   final double ambiguityMargin,
                                   final CalibrationStore calibrationStore) {
        this(registry, ambiguityMargin, calibrationStore, null,
             io.casehub.platform.api.nlp.PolitenessPenaltyPolicy.defaults(),
             noOpCorpusRegistry(), new IntentMetrics());
    }

    TemplateBackedIntentNormaliser(final UnifiedTemplateRegistry registry,
                                   final double ambiguityMargin,
                                   final CalibrationStore calibrationStore,
                                   final io.casehub.platform.api.nlp.PolitenessTextNormaliser politenessNormaliser,
                                   final io.casehub.platform.api.nlp.PolitenessPenaltyPolicy penaltyPolicy) {
        this(registry, ambiguityMargin, calibrationStore, politenessNormaliser, penaltyPolicy,
             noOpCorpusRegistry(), new IntentMetrics());
    }

    TemplateBackedIntentNormaliser(final UnifiedTemplateRegistry registry,
                                   final double ambiguityMargin,
                                   final CalibrationStore calibrationStore,
                                   final io.casehub.platform.api.nlp.PolitenessTextNormaliser politenessNormaliser,
                                   final io.casehub.platform.api.nlp.PolitenessPenaltyPolicy penaltyPolicy,
                                   final io.casehub.platform.api.nlp.VariationCorpusRegistry corpusRegistry,
                                   final IntentMetrics metrics) {
        this.registry             = java.util.Objects.requireNonNull(registry, "registry");
        this.ambiguityMargin      = ambiguityMargin;
        this.calibrationStore     = java.util.Objects.requireNonNull(calibrationStore, "calibrationStore");
        this.politenessNormaliser = politenessNormaliser;
        this.penaltyPolicy        = java.util.Objects.requireNonNull(penaltyPolicy, "penaltyPolicy");
        this.corpusRegistry       = java.util.Objects.requireNonNull(corpusRegistry, "corpusRegistry");
        this.metrics              = java.util.Objects.requireNonNull(metrics, "metrics");
    }

    @Override
    public IntentResolution resolve(final String text, final String namespace) {
        java.util.Optional<String> corpusHit = corpusRegistry.resolve(namespace)
                                                             .flatMap(c -> c.lookup(text));
        if (corpusHit.isPresent()) {
            CalibrationState state = calibrationStore.current(namespace);
            metrics.recordCorpusHit(namespace);
            return new IntentResolution.Resolved(
                    new AtomicIntent(corpusHit.get(), namespace, Set.of()),
                    ConfidenceScore.of(1.0, state.autoThreshold(), state.confirmThreshold()),
                    Map.of());
        }

        MatchTraceResult traceResult = registry.matchWithTrace(namespace, text);
        TemplateMatch    result      = traceResult.result();
        CalibrationState state       = calibrationStore.current(namespace);

        return switch (result) {
            case TemplateMatch.Matched m -> {
                IntentResolution resolution = resolveMatched(m, traceResult.trace(), text, namespace, state);
                if (resolution instanceof IntentResolution.Ambiguous) {
                    metrics.recordAmbiguous(namespace);
                } else {
                    metrics.recordStructuralHit(namespace);
                }
                yield resolution;
            }
            case TemplateMatch.NearMiss n -> {
                metrics.recordUnresolved(namespace);
                yield new IntentResolution.Unresolved(text);
            }
            case TemplateMatch.Unmatched u -> {
                metrics.recordUnresolved(namespace);
                yield new IntentResolution.OutOfScope(text,
                                                      "no matching intent in namespace '" + namespace + "'");
            }
        };
    }

    private IntentResolution resolveMatched(final TemplateMatch.Matched best,
                                            final MatchTrace trace,
                                            final String text,
                                            final String namespace,
                                            final CalibrationState state) {
        List<CandidateTrace> competing = trace.candidates().stream()
                                              .filter(c -> SUCCESSFUL_OUTCOMES.contains(c.outcome()))
                                              .filter(c -> c.score() > 0)
                                              .filter(c -> c.score() >= best.score() - ambiguityMargin)
                                              .toList();

        if (competing.size() <= 1) {
            return new IntentResolution.Resolved(
                    toIntent(best.templateName(), namespace, best.fields().keySet()),
                    ConfidenceScore.of(adjustedScore(text, best.score()),
                                       state.autoThreshold(), state.confirmThreshold()),
                    best.fields());
        }

        List<IntentResolution.Resolved> candidates = competing.stream()
                                                              .map(c -> new IntentResolution.Resolved(
                                                                      toIntent(c.templateName(), namespace, Set.of()),
                                                                      ConfidenceScore.of(adjustedScore(text, c.score()),
                                                                                         state.autoThreshold(), state.confirmThreshold()),
                                                                      Map.of()))
                                                              .toList();

        return new IntentResolution.Ambiguous(candidates);
    }

    private static AtomicIntent toIntent(final String templateName,
                                         final String namespace,
                                         final Set<String> parameters) {
        return new AtomicIntent(templateName, namespace, parameters);
    }

    private double adjustedScore(final String originalText, final double rawScore) {
        if (politenessNormaliser == null) {return rawScore;}
        io.casehub.platform.api.nlp.PolitenesDegree degree =
                politenessNormaliser.analyse(originalText).degree();
        return rawScore * penaltyPolicy.multiplierFor(degree);
    }

    private static io.casehub.platform.api.nlp.VariationCorpusRegistry noOpCorpusRegistry() {
        return new io.casehub.platform.api.nlp.VariationCorpusRegistry() {
            @Override
            public void register(String n, io.casehub.platform.api.nlp.ManagedVariationCorpus c)            {}

            @Override
            public java.util.Optional<io.casehub.platform.api.nlp.ManagedVariationCorpus> resolve(String n) {return java.util.Optional.empty();}

            @Override
            public java.util.Map<String, io.casehub.platform.api.nlp.ManagedVariationCorpus> discover()     {return java.util.Map.of();}

            @Override
            public boolean deregister(String n)                                                             {return false;}
        };
    }

}
