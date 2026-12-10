package io.casehub.platform.nlp.intent;

import io.casehub.platform.api.nlp.AtomicIntent;
import io.casehub.platform.api.nlp.IntentRegistry;
import io.casehub.platform.api.nlp.VariationCorpus;
import java.util.*;
import java.util.logging.Logger;
import java.util.stream.Collectors;
import java.util.stream.Stream;

public class PromotionPipeline {

    private static final Logger LOG = Logger.getLogger(PromotionPipeline.class.getName());

    private final CompositionGraphStore graphStore;
    private final CompositionEvaluator evaluator;
    private final VariationGenerator variationGenerator;
    private final CompositionValidator validator;
    private final IntentRegistry intentRegistry;
    private final VariationCorpus variationCorpus;
    private final PromotedIntentSourceRegistry sourceRegistry;
    private final CascadeCollapser cascadeCollapser;

    public PromotionPipeline(CompositionGraphStore graphStore,
                              CompositionEvaluator evaluator,
                              VariationGenerator variationGenerator,
                              CompositionValidator validator,
                              IntentRegistry intentRegistry,
                              VariationCorpus variationCorpus,
                              PromotedIntentSourceRegistry sourceRegistry,
                              CascadeCollapser cascadeCollapser) {
        this.graphStore = Objects.requireNonNull(graphStore);
        this.evaluator = Objects.requireNonNull(evaluator);
        this.variationGenerator = Objects.requireNonNull(variationGenerator);
        this.validator = Objects.requireNonNull(validator);
        this.intentRegistry = Objects.requireNonNull(intentRegistry);
        this.variationCorpus = Objects.requireNonNull(variationCorpus);
        this.sourceRegistry = Objects.requireNonNull(sourceRegistry);
        this.cascadeCollapser = Objects.requireNonNull(cascadeCollapser);
    }

    public PromotionResult promote(String candidateId) {
        var candidate = graphStore.findCandidate(candidateId).orElse(null);
        if (candidate == null) return new PromotionResult.NotFound(candidateId);
        if (candidate.state() != CandidateState.PROMOTABLE)
            return new PromotionResult.NotPromotable(candidateId, candidate.state());

        CompoundEvaluation evaluation = evaluator.evaluate(candidate);
        if (evaluation == null)
            return new PromotionResult.ValidationFailed(List.of("LLM evaluation failed"));
        String promotedName = evaluation.suggestedName();
        if (promotedName == null || promotedName.isBlank())
            return new PromotionResult.ValidationFailed(List.of("LLM did not suggest a name"));

        List<String> llmVariations = variationGenerator.llmGenerate(candidate, promotedName);
        List<Set<String>> componentVariationSets = candidate.components().stream()
            .map(c -> {
                Set<String> vars = variationCorpus.variationsOf(c.intentName());
                Set<String> all = new LinkedHashSet<>(vars);
                all.add(c.intentName());
                return all;
            }).toList();
        List<String> combVariations = variationGenerator.combinatorial(componentVariationSets, candidate.mode());

        Set<String> allVariations = Stream.concat(llmVariations.stream(), combVariations.stream())
            .map(String::toLowerCase)
            .collect(Collectors.toCollection(LinkedHashSet::new));

        ValidationResult validation = validator.validate(candidate, evaluation, List.copyOf(allVariations));
        if (!validation.valid()) {
            graphStore.updateState(candidateId, CandidateState.ACTIVE);
            return new PromotionResult.ValidationFailed(validation.failures());
        }

        if (intentRegistry.resolve(promotedName, candidate.namespace()).isPresent()) {
            variationCorpus.register(promotedName, allVariations);
            sourceRegistry.recordSource(promotedName, candidate.namespace(),
                candidateId, Set.of(), List.copyOf(allVariations));
            graphStore.updateState(candidateId, CandidateState.PROMOTED);
            return new PromotionResult.AlreadyPromoted(promotedName);
        }

        Set<String> mergedParams = candidate.components().stream()
            .map(c -> intentRegistry.resolve(c.intentName(), candidate.namespace()))
            .flatMap(Optional::stream)
            .flatMap(i -> i.parameters().stream())
            .collect(Collectors.toSet());
        AtomicIntent promoted = new AtomicIntent(promotedName, candidate.namespace(), mergedParams);
        intentRegistry.register(promoted);
        variationCorpus.register(promotedName, allVariations);
        sourceRegistry.recordSource(promotedName, candidate.namespace(),
            candidateId, mergedParams, List.copyOf(allVariations));

        graphStore.updateState(candidateId, CandidateState.PROMOTED);

        List<CascadeEffect> cascadeEffects = cascadeCollapser.collapse(
            promotedName, candidate.namespace(), candidate.tenancyId(), candidate.components());

        LOG.info("Promoted compound intent '" + promotedName + "' in namespace '"
            + candidate.namespace() + "' with " + allVariations.size() + " variations");

        return new PromotionResult.Success(promotedName, allVariations.size(), cascadeEffects);
    }
}
