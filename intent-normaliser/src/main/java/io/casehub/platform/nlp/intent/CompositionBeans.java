package io.casehub.platform.nlp.intent;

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
            Instance<dev.langchain4j.model.chat.ChatModel> chatModelInstance) {
        return createValidator(intentRegistry, templateRegistry, minCoherence,
            resolveLlmInvoker(chatModelInstance));
    }

    /**
     * Exposes the {@link dev.langchain4j.model.chat.ChatModel}-backed invoker as a bean for injection
     * points such as {@link LlmClauseDecomposer}. Without an {@code ChatModel}
     * the invoker returns {@code null}, which consumers treat as "no LLM answer".
     */
    @Produces
    @DefaultBean
    @ApplicationScoped
    io.casehub.platform.api.nlp.LlmInvoker llmInvoker(Instance<dev.langchain4j.model.chat.ChatModel> chatModelInstance) {
        return orNoOp(resolveLlmInvoker(chatModelInstance));
    }

    static io.casehub.platform.api.nlp.LlmInvoker orNoOp(io.casehub.platform.api.nlp.LlmInvoker llmInvoker) {
        return llmInvoker != null ? llmInvoker : (s, u, t) -> null;
    }

    @Produces
    @ApplicationScoped
    CompositionEvaluator compositionEvaluator(Instance<dev.langchain4j.model.chat.ChatModel> chatModelInstance) {
        io.casehub.platform.api.nlp.LlmInvoker llmInvoker = resolveLlmInvoker(chatModelInstance);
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
    VariationGenerator variationGenerator(Instance<dev.langchain4j.model.chat.ChatModel> chatModelInstance) {
        return new VariationGenerator(resolveLlmInvoker(chatModelInstance));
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
            Instance<dev.langchain4j.model.chat.ChatModel> chatModelInstance) {
        if (chatModelInstance.isUnsatisfied()) {return null;}
        dev.langchain4j.model.chat.ChatModel chatModel = chatModelInstance.get();
        return (systemPrompt, userPrompt, timeout) -> {
            var messages = new java.util.ArrayList<dev.langchain4j.data.message.ChatMessage>();
            if (systemPrompt != null && !systemPrompt.isEmpty()) {
                messages.add(dev.langchain4j.data.message.SystemMessage.from(systemPrompt));
            }
            messages.add(dev.langchain4j.data.message.UserMessage.from(userPrompt));
            var request  = dev.langchain4j.model.chat.request.ChatRequest.builder().messages(messages).build();
            var response = chatModel.chat(request);
            return response.aiMessage() != null ? response.aiMessage().text() : null;
        };
    }
}
