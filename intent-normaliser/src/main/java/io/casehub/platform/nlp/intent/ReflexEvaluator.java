package io.casehub.platform.nlp.intent;

import io.casehub.platform.api.nlp.ClauseResolution;
import io.casehub.platform.api.nlp.AtomicIntent;
import io.casehub.platform.api.nlp.BandAdjuster;
import io.casehub.platform.api.nlp.BandAdjustmentContext;
import io.casehub.platform.api.nlp.CalibrationState;
import io.casehub.platform.api.nlp.CalibrationStore;
import io.casehub.platform.api.nlp.ConfidenceScore;
import io.casehub.platform.api.nlp.ConfidenceScore.ConfidenceBand;
import io.casehub.platform.api.nlp.IntentNormaliser;
import io.casehub.platform.api.nlp.IntentRegistry;
import io.casehub.platform.api.nlp.IntentResolution;
import io.casehub.platform.api.nlp.ParameterResolver;
import io.casehub.platform.api.nlp.ResolutionTrace;
import io.casehub.platform.api.nlp.ToolMapping;
import io.casehub.platform.api.nlp.ToolMappingRegistry;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public class ReflexEvaluator {
    private static final double DECAY = 0.5;

    private final IntentNormaliser    normaliser;
    private final ToolMappingRegistry toolMappingRegistry;
    private final IntentRegistry      intentRegistry;
    private final ParameterResolver   parameterResolver;
    private final BandAdjuster        bandAdjuster;
    private final CalibrationStore    calibrationStore;


    public ReflexEvaluator(IntentNormaliser normaliser,
                           ToolMappingRegistry toolMappingRegistry,
                           IntentRegistry intentRegistry) {
        this(normaliser, toolMappingRegistry, intentRegistry, (fields, context) -> fields);
    }

    public ReflexEvaluator(IntentNormaliser normaliser,
                           ToolMappingRegistry toolMappingRegistry,
                           IntentRegistry intentRegistry,
                           ParameterResolver parameterResolver) {
        this(normaliser, toolMappingRegistry, intentRegistry, parameterResolver, BandAdjuster.identity());
    }

    public ReflexEvaluator(IntentNormaliser normaliser,
                           ToolMappingRegistry toolMappingRegistry,
                           IntentRegistry intentRegistry,
                           ParameterResolver parameterResolver,
                           BandAdjuster bandAdjuster) {
        this(normaliser, toolMappingRegistry, intentRegistry, parameterResolver, bandAdjuster, null);
    }

    public ReflexEvaluator(IntentNormaliser normaliser,
                           ToolMappingRegistry toolMappingRegistry,
                           IntentRegistry intentRegistry,
                           ParameterResolver parameterResolver,
                           BandAdjuster bandAdjuster,
                           CalibrationStore calibrationStore) {
        this.normaliser          = Objects.requireNonNull(normaliser, "normaliser");
        this.toolMappingRegistry = Objects.requireNonNull(toolMappingRegistry, "toolMappingRegistry");
        this.intentRegistry      = Objects.requireNonNull(intentRegistry, "intentRegistry");
        this.parameterResolver   = Objects.requireNonNull(parameterResolver, "parameterResolver");
        this.bandAdjuster        = Objects.requireNonNull(bandAdjuster, "bandAdjuster");
        this.calibrationStore    = calibrationStore;
    }


    public ReflexDecision evaluate(String text, List<String> namespaces) {
        return evaluate(text, namespaces, List.of());
    }

    public ReflexDecision evaluate(String text, List<String> namespaces,
                                   List<ResolutionTrace> context) {
        return evaluateInternal(text, namespaces, context, null);
    }

    public ReflexDecision evaluate(String text, List<String> namespaces,
                                   List<ResolutionTrace> context, String principalId) {
        Objects.requireNonNull(principalId, "principalId");
        return evaluateInternal(text, namespaces, context, principalId);
    }

    private ReflexDecision evaluateInternal(String text, List<String> namespaces,
                                            List<ResolutionTrace> context, String principalId) {
        Objects.requireNonNull(text, "text");
        Objects.requireNonNull(namespaces, "namespaces");
        Objects.requireNonNull(context, "context");

        List<String> prioritised = prioritiseByFrequency(namespaces, context);

        IntentResolution.Composed firstComposed = null;

        for (String namespace : prioritised) {
            IntentResolution resolution = normaliser.resolve(text, namespace);
            switch (resolution) {
                case IntentResolution.Resolved r -> {
                    ReflexDecision decision = evaluateResolution(resolution, namespace, context, principalId);
                    if (decision != null) {return decision;}
                }
                case IntentResolution.Ambiguous a -> {
                    ReflexDecision decision = evaluateResolution(resolution, namespace, context, principalId);
                    if (decision != null) {return decision;}
                }
                case IntentResolution.Composed composed -> {
                    if (firstComposed == null) {firstComposed = composed;}
                }
                case IntentResolution.Unresolved u -> {}
                case IntentResolution.OutOfScope o -> {}
            }
        }

        if (firstComposed == null) {return new ReflexDecision.Fallthrough();}

        List<ClauseResolution> mergedClauses = new ArrayList<>(firstComposed.clauses());
        for (int i = 0; i < mergedClauses.size(); i++) {
            ClauseResolution clause = mergedClauses.get(i);
            if (clause.resolution() instanceof IntentResolution.Resolved
                || clause.resolution() instanceof IntentResolution.Ambiguous) {
                continue;
            }
            for (String namespace : prioritised) {
                IntentResolution clauseRes = normaliser.resolve(clause.clauseText(), namespace);
                if (clauseRes instanceof IntentResolution.Resolved
                    || clauseRes instanceof IntentResolution.Ambiguous) {
                    mergedClauses.set(i, new ClauseResolution(clause.clauseText(), clauseRes));
                    break;
                }
            }
        }

        var merged = new IntentResolution.Composed(mergedClauses, firstComposed.mode());
        return evaluateComposed(merged, context, principalId);
    }

    private ReflexDecision evaluateResolution(IntentResolution resolution,
                                              String namespace,
                                              List<ResolutionTrace> context,
                                              String principalId) {
        return switch (resolution) {
            case IntentResolution.Resolved resolved -> evaluateResolved(resolved, namespace, context, principalId);
            case IntentResolution.Ambiguous ambiguous -> new ReflexDecision.Ambiguous(ambiguous.candidates());
            case IntentResolution.Unresolved u -> null;
            case IntentResolution.OutOfScope o -> null;
            case IntentResolution.Composed c -> evaluateComposed(c, context, principalId);
        };
    }

    private ReflexDecision evaluateResolved(IntentResolution.Resolved resolved,
                                            String namespace,
                                            List<ResolutionTrace> context,
                                            String principalId) {
        ConfidenceBand effectiveBand = resolved.confidence().band();
        if (principalId != null) {
            if (calibrationStore != null) {
                CalibrationState perPrincipalState = calibrationStore.current(namespace, principalId);
                ConfidenceScore rescored = ConfidenceScore.of(
                        resolved.confidence().score(),
                        perPrincipalState.autoThreshold(),
                        perPrincipalState.confirmThreshold());
                effectiveBand = rescored.band();
            }
            effectiveBand = bandAdjuster.adjust(
                    effectiveBand, new BandAdjustmentContext(
                            principalId, resolved.intent().name(), namespace, resolved.patternIndex()));
        }

        return switch (effectiveBand) {
            case AUTO_EXECUTE -> evaluateAutoExecute(resolved, namespace, context);
            case CONFIRM -> new ReflexDecision.Confirm(resolved);
            case ESCALATE -> null;
        };
    }

    private ReflexDecision evaluateAutoExecute(IntentResolution.Resolved resolved,
                                               String namespace,
                                               List<ResolutionTrace> context) {
        Optional<ToolMapping> mapping = toolMappingRegistry.resolve(
                resolved.intent().name(), namespace);
        if (mapping.isEmpty()) {return null;}

        Map<String, String> enrichedFields = parameterResolver.resolve(
                resolved.extractedFields(), context);

        IntentResolution.Resolved enriched = new IntentResolution.Resolved(
                resolved.intent(), resolved.confidence(), enrichedFields);

        if (!parametersComplete(enriched, namespace)) {
            return new ReflexDecision.Fallthrough();
        }

        return new ReflexDecision.Execute(enriched, mapping.get());
    }

    private ReflexDecision evaluateComposed(IntentResolution.Composed composed,
                                            List<ResolutionTrace> context,
                                            String principalId) {
        List<ReflexDecision.ClauseDecision> clauseDecisions = new ArrayList<>();
        boolean                             anyAmbiguous    = false;
        boolean                             anyEscalate     = false;

        for (ClauseResolution clause : composed.clauses()) {
            ReflexDecision clauseDecision;
            if (clause.resolution() instanceof IntentResolution.Resolved resolved) {
                String clauseNamespace = resolved.intent().namespace();
                clauseDecision = evaluateResolution(clause.resolution(), clauseNamespace, context, principalId);
                if (clauseDecision == null) {clauseDecision = new ReflexDecision.Fallthrough();}
            } else if (clause.resolution() instanceof IntentResolution.Ambiguous) {
                anyAmbiguous   = true;
                clauseDecision = new ReflexDecision.Fallthrough();
            } else {
                clauseDecision = new ReflexDecision.Fallthrough();
            }

            if (clauseDecision instanceof ReflexDecision.Ambiguous) {anyAmbiguous = true;}
            if (clauseDecision instanceof ReflexDecision.Fallthrough
                && clause.resolution() instanceof IntentResolution.Resolved r
                && r.confidence().band() == ConfidenceBand.ESCALATE) {
                anyEscalate = true;
            }

            clauseDecisions.add(new ReflexDecision.ClauseDecision(
                    clause.clauseText(), clauseDecision));
        }

        if (anyAmbiguous || anyEscalate) {return new ReflexDecision.Fallthrough();}
        if (clauseDecisions.size() < 2) {return new ReflexDecision.Fallthrough();}

        return new ReflexDecision.ComposedExecute(clauseDecisions, composed.mode());
    }


    private boolean parametersComplete(IntentResolution.Resolved resolved, String namespace) {
        Optional<AtomicIntent> registered = intentRegistry.resolve(
                resolved.intent().name(), namespace);
        if (registered.isEmpty()) {return true;}
        return resolved.extractedFields().keySet().containsAll(registered.get().parameters());
    }

    private static List<String> prioritiseByFrequency(List<String> namespaces,
                                                      List<ResolutionTrace> context) {
        if (context.isEmpty()) {return namespaces;}

        Map<String, Double> scores = new HashMap<>();
        int                 n      = context.size();
        for (int i = 0; i < n; i++) {
            String ns = context.get(i).namespace();
            scores.merge(ns, Math.pow(DECAY, n - i - 1), Double::sum);
        }

        List<String> sorted = new ArrayList<>(namespaces);
        sorted.sort(Comparator.comparingDouble(
                (String ns) -> scores.getOrDefault(ns, 0.0)).reversed());
        return sorted;
    }

}
