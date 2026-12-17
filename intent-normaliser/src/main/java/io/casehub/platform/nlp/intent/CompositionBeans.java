package io.casehub.platform.nlp.intent;

import io.casehub.platform.agent.AgentProvider;
import io.casehub.platform.api.identity.CurrentPrincipal;
import io.casehub.platform.api.nlp.IntentRegistry;
import io.casehub.template.registry.UnifiedTemplateRegistry;
import io.quarkus.arc.DefaultBean;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.enterprise.inject.Produces;
import org.eclipse.microprofile.config.inject.ConfigProperty;

@ApplicationScoped
public class CompositionBeans {

    @Produces
    @DefaultBean
    @ApplicationScoped
    CompositionGraphStore noOpCompositionGraphStore() {
        return new NoOpCompositionGraphStore();
    }

    @Produces
    @ApplicationScoped
    CompositionValidator compositionValidator(
            IntentRegistry intentRegistry,
            UnifiedTemplateRegistry templateRegistry,
            @ConfigProperty(name = "casehub.intent.composition.coherence-min",
                            defaultValue = "0.7") double minCoherence,
            Instance<AgentProvider> agentProviderInstance) {
        return createValidator(intentRegistry, templateRegistry, minCoherence,
            resolveLlmInvoker(agentProviderInstance));
    }

    @Produces
    @ApplicationScoped
    CompositionEvaluator compositionEvaluator(Instance<AgentProvider> agentProviderInstance) {
        io.casehub.platform.api.nlp.LlmInvoker llmInvoker = resolveLlmInvoker(agentProviderInstance);
        return new CompositionEvaluator(llmInvoker != null ? llmInvoker : (s, u, t) -> null);
    }

    @Produces
    @ApplicationScoped
    MechanicalScorer mechanicalScorer(CompositionGraphStore graphStore) {
        return new MechanicalScorer(graphStore);
    }

    @Produces
    @ApplicationScoped
    EvaluationTrigger evaluationTrigger(
            CompositionGraphStore graphStore,
            @ConfigProperty(name = "casehub.intent.composition.evaluation-threshold",
                            defaultValue = "0.5") double threshold,
            @ConfigProperty(name = "casehub.intent.composition.max-evaluation-attempts",
                            defaultValue = "3") int maxAttempts) {
        return new EvaluationTrigger(graphStore, threshold, maxAttempts);
    }

    @Produces
    @ApplicationScoped
    CompositionObserver compositionObserver(
            CompositionGraphStore graphStore,
            CurrentPrincipal currentPrincipal) {
        return new CompositionObserver(graphStore, currentPrincipal::tenancyId);
    }

    @Produces
    @ApplicationScoped
    VariationGenerator variationGenerator(Instance<AgentProvider> agentProviderInstance) {
        return new VariationGenerator(resolveLlmInvoker(agentProviderInstance));
    }

    @Produces
    @ApplicationScoped
    CascadeCollapser cascadeCollapser(
            CompositionGraphStore graphStore,
            @ConfigProperty(name = "casehub.intent.composition.cascade-depth-limit",
                            defaultValue = "3") int depthLimit) {
        return new CascadeCollapser(graphStore, depthLimit);
    }

    @Produces
    @ApplicationScoped
    PromotedIntentSourceRegistry promotedIntentSourceRegistry() {
        return new PromotedIntentSourceRegistry();
    }

    @Produces
    @ApplicationScoped
    PromotionPipeline promotionPipeline(
            CompositionGraphStore graphStore,
            CompositionEvaluator evaluator,
            VariationGenerator variationGenerator,
            CompositionValidator validator,
            IntentRegistry intentRegistry,
            Instance<io.casehub.platform.api.nlp.VariationCorpus> variationCorpusInstance,
            PromotedIntentSourceRegistry sourceRegistry,
            CascadeCollapser cascadeCollapser) {
        io.casehub.platform.api.nlp.VariationCorpus corpus = variationCorpusInstance.isUnsatisfied()
                                                             ? new NoOpVariationCorpus() : variationCorpusInstance.get();
        return new PromotionPipeline(graphStore, evaluator, variationGenerator,
                                     validator, intentRegistry, corpus, sourceRegistry, cascadeCollapser);
    }

    @Produces
    @ApplicationScoped
    CompositionPromotionService compositionPromotionService(
            CompositionGraphStore graphStore,
            PromotionPipeline pipeline) {
        return new CompositionPromotionService(graphStore, pipeline);
    }

    @Produces
    @io.quarkus.arc.DefaultBean
    CorpusCoOccurrenceAnalyser corpusAnalyser(
            ResolutionEventStore eventStore,
            CompositionGraphStore graphStore,
            @ConfigProperty(name = "casehub.intent.composition.corpus.session-timeout",
                            defaultValue = "300") int sessionTimeout,
            @ConfigProperty(name = "casehub.intent.composition.corpus.min-cooccurrence",
                            defaultValue = "3") int minCoOccurrence,
            @ConfigProperty(name = "casehub.intent.composition.corpus.npmi-threshold",
                            defaultValue = "0.3") double npmiThreshold) {
        return new CorpusCoOccurrenceAnalyser(eventStore, graphStore,
                                              sessionTimeout, minCoOccurrence, npmiThreshold);
    }


    private static class NoOpVariationCorpus implements io.casehub.platform.api.nlp.VariationCorpus {
        @Override
        public java.util.Optional<String> lookup(String s)      {return java.util.Optional.empty();}

        @Override
        public void register(String c, java.util.Set<String> v) {}

        @Override
        public java.util.Set<String> variationsOf(String c)     {return java.util.Set.of();}

        @Override
        public int size()                                       {return 0;}
    }


    static CompositionValidator createValidator(IntentRegistry intentRegistry,
                                                 UnifiedTemplateRegistry templateRegistry,
                                                 double minCoherence,
                                                 io.casehub.platform.api.nlp.LlmInvoker llmInvoker) {
        return new CompositionValidator(intentRegistry, templateRegistry, minCoherence, llmInvoker);
    }

    private static io.casehub.platform.api.nlp.LlmInvoker resolveLlmInvoker(
            Instance<AgentProvider> agentProviderInstance) {
        if (agentProviderInstance.isUnsatisfied()) return null;
        AgentProvider provider = agentProviderInstance.get();
        return (systemPrompt, userPrompt, timeout) ->
            provider.invokeBlocking(systemPrompt, userPrompt, timeout).text();
    }
}
