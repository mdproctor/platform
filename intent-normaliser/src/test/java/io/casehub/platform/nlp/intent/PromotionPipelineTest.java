package io.casehub.platform.nlp.intent;

import io.casehub.platform.api.nlp.AtomicIntent;
import io.casehub.platform.api.nlp.CompositionMode;
import io.casehub.platform.api.nlp.IntentRegistry;
import io.casehub.template.registry.TemplateMatch;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.assertj.core.api.Assertions.*;

class PromotionPipelineTest {

    private InMemoryCompositionGraphStore graphStore;
    private PromotionPipeline pipeline;
    private IntentRegistry intentRegistry;
    private PromotedIntentSourceRegistry sourceRegistry;

    private static final io.casehub.platform.api.nlp.LlmInvoker LLM = (sys, usr, timeout) -> {
        if (sys.contains("phrasings"))
            return "[\"check balance and transfer\", \"balance check then transfer\"]";
        if (sys.contains("parameter"))
            return "{\"safe\": true, \"reason\": \"compatible\"}";
        if (sys.contains("unbounded"))
            return "{\"bounded\": true, \"reason\": \"bounded\"}";
        return "{\"coherence\": 0.9, \"distinctiveness\": 0.8, " +
            "\"suggestedName\": \"check-and-transfer\", \"suggestedBoundary\": [\"check-balance\", \"transfer\"]}";
    };

    @BeforeEach
    void setUp() {
        graphStore = new InMemoryCompositionGraphStore();
        intentRegistry = new SimpleIntentRegistry();
        intentRegistry.register(new AtomicIntent("check-balance", "banking", Set.of("accountId")));
        intentRegistry.register(new AtomicIntent("transfer", "banking", Set.of("toAccountId", "amount")));

        var variationCorpus = new InMemoryVariationCorpus();
        sourceRegistry = new PromotedIntentSourceRegistry();
        var evaluator = new CompositionEvaluator(LLM);
        var variationGen = new VariationGenerator(LLM);
        var stubRegistry = new StubTemplateRegistry();
        stubRegistry.willMatchStructurally(new TemplateMatch.Unmatched(""));
        var validator = new CompositionValidator(intentRegistry,
            stubRegistry, 0.7, LLM);
        var cascadeCollapser = new CascadeCollapser(graphStore, 3);

        pipeline = new PromotionPipeline(graphStore, evaluator, variationGen,
            validator, intentRegistry, variationCorpus, sourceRegistry, cascadeCollapser);
    }

    @Test
    void successfulPromotion() {
        String id = graphStore.recordObservation("banking", "t1",
            List.of(new ComponentRef("check-balance", 0), new ComponentRef("transfer", 1)),
            CompositionMode.SEQUENTIAL, ObservationSource.SESSION_REPORTED);
        graphStore.updateState(id, CandidateState.PROMOTABLE);

        var result = pipeline.promote(id);

        assertThat(result).isInstanceOf(PromotionResult.Success.class);
        var success = (PromotionResult.Success) result;
        assertThat(success.intentName()).isEqualTo("check-and-transfer");
        assertThat(intentRegistry.resolve("check-and-transfer", "banking")).isPresent();
        assertThat(sourceRegistry.findSource("check-and-transfer", "banking")).isPresent();
    }

    @Test
    void notFoundReturnsNotFound() {
        var result = pipeline.promote("nonexistent");
        assertThat(result).isInstanceOf(PromotionResult.NotFound.class);
    }

    @Test
    void notPromotableReturnsNotPromotable() {
        String id = graphStore.recordObservation("banking", "t1",
            List.of(new ComponentRef("check-balance", 0), new ComponentRef("transfer", 1)),
            CompositionMode.SEQUENTIAL, ObservationSource.SESSION_REPORTED);

        var result = pipeline.promote(id);

        assertThat(result).isInstanceOf(PromotionResult.NotPromotable.class);
    }

    private static class SimpleIntentRegistry implements IntentRegistry {
        private final Map<String, AtomicIntent> intents = new LinkedHashMap<>();

        @Override
        public void register(AtomicIntent intent) {
            intents.put(intent.namespace() + ":" + intent.name(), intent);
        }

        @Override
        public Optional<AtomicIntent> resolve(String name, String namespace) {
            return Optional.ofNullable(intents.get(namespace + ":" + name));
        }

        @Override
        public Set<AtomicIntent> allIntents(String namespace) {
            var result = new LinkedHashSet<AtomicIntent>();
            for (var entry : intents.values()) {
                if (entry.namespace().equals(namespace)) result.add(entry);
            }
            return result;
        }
    }
}
