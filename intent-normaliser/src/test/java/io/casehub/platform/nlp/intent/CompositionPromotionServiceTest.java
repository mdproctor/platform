package io.casehub.platform.nlp.intent;

import io.casehub.platform.api.nlp.AtomicIntent;
import io.casehub.platform.api.nlp.CompositionMode;
import io.casehub.platform.api.nlp.IntentRegistry;
import io.casehub.template.registry.TemplateMatch;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.assertj.core.api.Assertions.*;

class CompositionPromotionServiceTest {

    private InMemoryCompositionGraphStore graphStore;
    private CompositionPromotionService service;

    @BeforeEach
    void setUp() {
        graphStore = new InMemoryCompositionGraphStore();
        IntentRegistry registry = new SimpleIntentRegistry();
        registry.register(new AtomicIntent("a", "ns", Set.of()));
        registry.register(new AtomicIntent("b", "ns", Set.of()));

        io.casehub.platform.api.nlp.LlmInvoker llm = (sys, usr, t) -> {
            if (sys.contains("phrasings")) return "[\"a and b\"]";
            if (sys.contains("parameter")) return "{\"safe\": true, \"reason\": \"ok\"}";
            if (sys.contains("unbounded")) return "{\"bounded\": true, \"reason\": \"ok\"}";
            return "{\"coherence\": 0.9, \"distinctiveness\": 0.8, \"suggestedName\": \"ab\", \"suggestedBoundary\": []}";
        };
        var evaluator = new CompositionEvaluator(llm);
        var variationGen = new VariationGenerator(llm);
        var stubRegistry = new StubTemplateRegistry();
        stubRegistry.willMatchStructurally(new TemplateMatch.Unmatched(""));
        var validator = new CompositionValidator(registry, stubRegistry, 0.0, llm);
        var corpus = new InMemoryVariationCorpus();
        var sourceRegistry = new PromotedIntentSourceRegistry();
        var cascadeCollapser = new CascadeCollapser(graphStore, 3);
        var pipeline = new PromotionPipeline(graphStore, evaluator, variationGen,
            validator, registry, corpus, sourceRegistry, cascadeCollapser);
        service = new CompositionPromotionService(graphStore, pipeline);
    }

    @Test
    void listPromotableReturnsPromotableCandidates() {
        String id = graphStore.recordObservation("ns", "t1",
            List.of(new ComponentRef("a", 0), new ComponentRef("b", 1)),
            CompositionMode.SEQUENTIAL, ObservationSource.SESSION_REPORTED);
        graphStore.updateState(id, CandidateState.PROMOTABLE);

        var result = service.listPromotable("ns", "t1");

        assertThat(result).hasSize(1);
        assertThat(result.get(0).candidateId()).isEqualTo(id);
    }

    @Test
    void approvePromotesCandidate() {
        String id = graphStore.recordObservation("ns", "t1",
            List.of(new ComponentRef("a", 0), new ComponentRef("b", 1)),
            CompositionMode.SEQUENTIAL, ObservationSource.SESSION_REPORTED);
        graphStore.updateState(id, CandidateState.PROMOTABLE);

        var result = service.approve(id);

        assertThat(result).isInstanceOf(PromotionResult.Success.class);
    }

    @Test
    void rejectTransitionsToRejected() {
        String id = graphStore.recordObservation("ns", "t1",
            List.of(new ComponentRef("a", 0), new ComponentRef("b", 1)),
            CompositionMode.SEQUENTIAL, ObservationSource.SESSION_REPORTED);
        graphStore.updateState(id, CandidateState.PROMOTABLE);

        service.reject(id);

        assertThat(graphStore.findCandidate(id).get().state()).isEqualTo(CandidateState.REJECTED);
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
