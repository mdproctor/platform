package io.casehub.platform.nlp.intent;

import io.casehub.platform.api.nlp.AtomicIntent;
import io.casehub.platform.api.nlp.ConfidenceScore;
import io.casehub.platform.api.nlp.IntentNormaliser;
import io.casehub.platform.api.nlp.IntentRegistry;
import io.casehub.platform.api.nlp.IntentResolution;
import io.casehub.platform.api.nlp.ParameterResolver;
import io.casehub.platform.api.nlp.ResolutionTrace;
import io.casehub.platform.api.nlp.ToolMapping;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

class ReflexEvaluatorTest {

    private static final String NS = "test:ns";
    private static final String NS2 = "test:ns2";
    private static final List<String> NAMESPACES = List.of(NS);

    private StubNormaliser normaliser;
    private InMemoryToolMappingRegistry toolMappings;
    private SimpleIntentRegistry intentRegistry;
    private ReflexEvaluator evaluator;

    @BeforeEach
    void setUp() {
        normaliser = new StubNormaliser();
        toolMappings = new InMemoryToolMappingRegistry();
        intentRegistry = new SimpleIntentRegistry();
        evaluator = new ReflexEvaluator(normaliser, toolMappings, intentRegistry);
    }

    @Test
    void autoExecuteWithCompleteParamsReturnsExecute() {
        var intent = new AtomicIntent("greet", NS, Set.of("name"));
        intentRegistry.register(intent);
        toolMappings.register(new ToolMapping("greet", NS, "say_hello", Map.of()));
        normaliser.stub(NS, resolved(intent, 0.98, Map.of("name", "Alice")));

        ReflexDecision decision = evaluator.evaluate("hello Alice", NAMESPACES);

        assertInstanceOf(ReflexDecision.Execute.class, decision);
        var exec = (ReflexDecision.Execute) decision;
        assertEquals("greet", exec.resolved().intent().name());
        assertEquals("say_hello", exec.toolMapping().toolName());
        assertEquals("Alice", exec.resolved().extractedFields().get("name"));
    }

    @Test
    void autoExecuteWithNoParamsReturnsExecute() {
        var intent = new AtomicIntent("status", NS, Set.of());
        intentRegistry.register(intent);
        toolMappings.register(new ToolMapping("status", NS, "get_status", Map.of()));
        normaliser.stub(NS, resolved(intent, 0.99, Map.of()));

        ReflexDecision decision = evaluator.evaluate("check status", NAMESPACES);

        assertInstanceOf(ReflexDecision.Execute.class, decision);
    }

    @Test
    void confirmBandReturnsConfirm() {
        var intent = new AtomicIntent("transfer", NS, Set.of("amount"));
        intentRegistry.register(intent);
        normaliser.stub(NS, resolved(intent, 0.85, Map.of("amount", "500")));

        ReflexDecision decision = evaluator.evaluate("transfer 500", NAMESPACES);

        assertInstanceOf(ReflexDecision.Confirm.class, decision);
        var confirm = (ReflexDecision.Confirm) decision;
        assertEquals("transfer", confirm.resolved().intent().name());
    }

    @Test
    void escalateBandReturnsFallthrough() {
        var intent = new AtomicIntent("vague", NS, Set.of());
        intentRegistry.register(intent);
        normaliser.stub(NS, resolved(intent, 0.5, Map.of()));

        ReflexDecision decision = evaluator.evaluate("maybe do something", NAMESPACES);

        assertInstanceOf(ReflexDecision.Fallthrough.class, decision);
    }

    @Test
    void autoExecuteWithIncompleteParamsReturnsFallthrough() {
        var intent = new AtomicIntent("pay", NS, Set.of("billType", "amount"));
        intentRegistry.register(intent);
        toolMappings.register(new ToolMapping("pay", NS, "make_payment", Map.of()));
        normaliser.stub(NS, resolved(intent, 0.98, Map.of("billType", "electricity")));

        ReflexDecision decision = evaluator.evaluate("pay electricity bill", NAMESPACES);

        assertInstanceOf(ReflexDecision.Fallthrough.class, decision);
    }

    @Test
    void ambiguousResolutionReturnsAmbiguous() {
        var intent1 = resolved(new AtomicIntent("a", NS, Set.of()), 0.95, Map.of());
        var intent2 = resolved(new AtomicIntent("b", NS, Set.of()), 0.94, Map.of());
        normaliser.stub(NS, new IntentResolution.Ambiguous(List.of(intent1, intent2)));

        ReflexDecision decision = evaluator.evaluate("ambiguous text", NAMESPACES);

        assertInstanceOf(ReflexDecision.Ambiguous.class, decision);
        assertEquals(2, ((ReflexDecision.Ambiguous) decision).candidates().size());
    }

    @Test
    void unresolvedInAllNamespacesReturnsFallthrough() {
        normaliser.stub(NS, new IntentResolution.Unresolved("unknown text"));

        ReflexDecision decision = evaluator.evaluate("unknown text", NAMESPACES);

        assertInstanceOf(ReflexDecision.Fallthrough.class, decision);
    }

    @Test
    void outOfScopeReturnsFallthrough() {
        normaliser.stub(NS, new IntentResolution.OutOfScope("joke", "not in scope"));

        ReflexDecision decision = evaluator.evaluate("joke", NAMESPACES);

        assertInstanceOf(ReflexDecision.Fallthrough.class, decision);
    }

    @Test
    void noToolMappingContinuesToNextNamespace() {
        var intent1 = new AtomicIntent("greet", NS, Set.of());
        intentRegistry.register(intent1);
        normaliser.stub(NS, resolved(intent1, 0.98, Map.of()));

        var intent2 = new AtomicIntent("greet", NS2, Set.of());
        intentRegistry.register(intent2);
        toolMappings.register(new ToolMapping("greet", NS2, "say_hello", Map.of()));
        normaliser.stub(NS2, resolved(intent2, 0.98, Map.of()));

        ReflexDecision decision = evaluator.evaluate("hello", List.of(NS, NS2));

        assertInstanceOf(ReflexDecision.Execute.class, decision);
        assertEquals(NS2, ((ReflexDecision.Execute) decision).resolved().intent().namespace());
    }

    @Test
    void unresolvedInFirstNamespaceContinuesToSecond() {
        normaliser.stub(NS, new IntentResolution.Unresolved("check status"));

        var intent = new AtomicIntent("status", NS2, Set.of());
        intentRegistry.register(intent);
        toolMappings.register(new ToolMapping("status", NS2, "get_status", Map.of()));
        normaliser.stub(NS2, resolved(intent, 0.99, Map.of()));

        ReflexDecision decision = evaluator.evaluate("check status", List.of(NS, NS2));

        assertInstanceOf(ReflexDecision.Execute.class, decision);
        assertEquals("status", ((ReflexDecision.Execute) decision).resolved().intent().name());
    }

    @Test
    void emptyNamespacesReturnsFallthrough() {
        ReflexDecision decision = evaluator.evaluate("anything", List.of());

        assertInstanceOf(ReflexDecision.Fallthrough.class, decision);
    }

    @Test
    void contextAwareEvaluateEnrichesFieldsBeforeCompletenessCheck() {
        var intent = new AtomicIntent("transfer", NS, Set.of("amount", "toAccountId"));
        intentRegistry.register(intent);
        toolMappings.register(new ToolMapping("transfer", NS, "do_transfer", Map.of()));

        normaliser.stub(NS, resolved(intent, 0.98, Map.of("toAccountId", "savings")));

        ParameterResolver resolver = (fields, context) -> {
            var enriched = new java.util.HashMap<>(fields);
            if (!context.isEmpty()) {
                String priorBalance = context.get(0).fields().get("balance");
                if (priorBalance != null) {
                    enriched.put("amount", String.valueOf(Integer.parseInt(priorBalance) / 2));
                }
            }
            return Map.copyOf(enriched);
        };

        var contextEvaluator = new ReflexEvaluator(normaliser, toolMappings, intentRegistry, resolver);

        var priorTrace = new ResolutionTrace("check-balance", NS,
                Map.of("balance", "4230"), "Balance: $4,230");

        ReflexDecision decision = contextEvaluator.evaluate("transfer half to savings",
                NAMESPACES, List.of(priorTrace));

        assertInstanceOf(ReflexDecision.Execute.class, decision);
        var exec = (ReflexDecision.Execute) decision;
        assertEquals("2115", exec.resolved().extractedFields().get("amount"));
        assertEquals("savings", exec.resolved().extractedFields().get("toAccountId"));
    }

    @Test
    void contextAwareEvaluateWithEmptyContextBehavesLikeStateless() {
        var intent = new AtomicIntent("greet", NS, Set.of("name"));
        intentRegistry.register(intent);
        toolMappings.register(new ToolMapping("greet", NS, "say_hello", Map.of()));
        normaliser.stub(NS, resolved(intent, 0.98, Map.of("name", "Alice")));

        ReflexDecision decision = evaluator.evaluate("hello Alice", NAMESPACES, List.of());

        assertInstanceOf(ReflexDecision.Execute.class, decision);
    }

    @Test
    void contextAwareEvaluateStillFallsThroughWhenIncomplete() {
        var intent = new AtomicIntent("transfer", NS, Set.of("amount", "toAccountId"));
        intentRegistry.register(intent);
        toolMappings.register(new ToolMapping("transfer", NS, "do_transfer", Map.of()));
        normaliser.stub(NS, resolved(intent, 0.98, Map.of("toAccountId", "savings")));

        var noopEvaluator = new ReflexEvaluator(normaliser, toolMappings, intentRegistry,
                (fields, context) -> fields);

        ReflexDecision decision = noopEvaluator.evaluate("transfer to savings",
                NAMESPACES, List.of());

        assertInstanceOf(ReflexDecision.Fallthrough.class, decision);
    }

    @Test
    void enrichedFieldsFlowToExecuteDecision() {
        var intent = new AtomicIntent("transfer", NS, Set.of("amount"));
        intentRegistry.register(intent);
        toolMappings.register(new ToolMapping("transfer", NS, "do_transfer", Map.of()));
        normaliser.stub(NS, resolved(intent, 0.98, Map.of()));

        ParameterResolver resolver = (fields, context) -> Map.of("amount", "500");

        var contextEvaluator = new ReflexEvaluator(normaliser, toolMappings, intentRegistry, resolver);

        ReflexDecision decision = contextEvaluator.evaluate("transfer", NAMESPACES, List.of());

        assertInstanceOf(ReflexDecision.Execute.class, decision);
        assertEquals("500", ((ReflexDecision.Execute) decision).resolved().extractedFields().get("amount"));
    }


    @Test
    void emptyContextPreservesNamespaceOrder() {
        var intentA = new AtomicIntent("action", NS, Set.of());
        intentRegistry.register(intentA);
        toolMappings.register(new ToolMapping("action", NS, "do_a", Map.of()));
        normaliser.stub(NS, resolved(intentA, 0.98, Map.of()));

        var intentB = new AtomicIntent("action", NS2, Set.of());
        intentRegistry.register(intentB);
        toolMappings.register(new ToolMapping("action", NS2, "do_b", Map.of()));
        normaliser.stub(NS2, resolved(intentB, 0.98, Map.of()));

        ReflexDecision decision = evaluator.evaluate("do action", List.of(NS, NS2), List.of());

        assertInstanceOf(ReflexDecision.Execute.class, decision);
        assertEquals(NS, ((ReflexDecision.Execute) decision).resolved().intent().namespace());
    }

    @Test
    void recentNamespacePreferredOverConfiguredOrder() {
        var intentA = new AtomicIntent("action", NS, Set.of());
        intentRegistry.register(intentA);
        toolMappings.register(new ToolMapping("action", NS, "do_a", Map.of()));
        normaliser.stub(NS, resolved(intentA, 0.98, Map.of()));

        var intentB = new AtomicIntent("action", NS2, Set.of());
        intentRegistry.register(intentB);
        toolMappings.register(new ToolMapping("action", NS2, "do_b", Map.of()));
        normaliser.stub(NS2, resolved(intentB, 0.98, Map.of()));

        var trace = new ResolutionTrace("prior", NS2, Map.of(), "ok");

        ReflexDecision decision = evaluator.evaluate("do action",
                                                     List.of(NS, NS2), List.of(trace));

        assertInstanceOf(ReflexDecision.Execute.class, decision);
        assertEquals(NS2, ((ReflexDecision.Execute) decision).resolved().intent().namespace());
    }

    @Test
    void contextSwitchRecencyBeatsRawCount() {
        var intentA = new AtomicIntent("action", NS, Set.of());
        intentRegistry.register(intentA);
        toolMappings.register(new ToolMapping("action", NS, "do_a", Map.of()));
        normaliser.stub(NS, resolved(intentA, 0.98, Map.of()));

        var intentB = new AtomicIntent("action", NS2, Set.of());
        intentRegistry.register(intentB);
        toolMappings.register(new ToolMapping("action", NS2, "do_b", Map.of()));
        normaliser.stub(NS2, resolved(intentB, 0.98, Map.of()));

        var traces = List.of(
                new ResolutionTrace("a1", NS, Map.of(), "ok"),
                new ResolutionTrace("a2", NS, Map.of(), "ok"),
                new ResolutionTrace("a3", NS, Map.of(), "ok"),
                new ResolutionTrace("a4", NS, Map.of(), "ok"),
                new ResolutionTrace("a5", NS, Map.of(), "ok"),
                new ResolutionTrace("b1", NS2, Map.of(), "ok"),
                new ResolutionTrace("b2", NS2, Map.of(), "ok")
                            );

        ReflexDecision decision = evaluator.evaluate("do action",
                                                     List.of(NS, NS2), traces);

        assertInstanceOf(ReflexDecision.Execute.class, decision);
        assertEquals(NS2, ((ReflexDecision.Execute) decision).resolved().intent().namespace());
    }

    @Test
    void traceNamespaceNotInProvidedListIsIgnored() {
        var intent = new AtomicIntent("action", NS, Set.of());
        intentRegistry.register(intent);
        toolMappings.register(new ToolMapping("action", NS, "do_a", Map.of()));
        normaliser.stub(NS, resolved(intent, 0.98, Map.of()));

        var trace = new ResolutionTrace("other", "unknown:ns", Map.of(), "ok");

        ReflexDecision decision = evaluator.evaluate("do action",
                                                     List.of(NS), List.of(trace));

        assertInstanceOf(ReflexDecision.Execute.class, decision);
        assertEquals(NS, ((ReflexDecision.Execute) decision).resolved().intent().namespace());
    }


    @Test
    void composedAllAutoExecuteProducesComposedExecute() {
        var intent1 = new AtomicIntent("lights-on", NS, Set.of());
        var intent2 = new AtomicIntent("lock-door", NS, Set.of());
        intentRegistry.register(intent1);
        intentRegistry.register(intent2);
        toolMappings.register(new ToolMapping("lights-on", NS, "lightsOn", Map.of()));
        toolMappings.register(new ToolMapping("lock-door", NS, "lockDoor", Map.of()));

        var r1 = resolved(intent1, 0.99, Map.of());
        var r2 = resolved(intent2, 0.98, Map.of());
        var composed = new IntentResolution.Composed(
                List.of(new io.casehub.platform.api.nlp.ClauseResolution("turn on lights", r1),
                        new io.casehub.platform.api.nlp.ClauseResolution("lock the door", r2)),
                io.casehub.platform.api.nlp.CompositionMode.UNORDERED);

        normaliser.stub(NS, composed);

        ReflexDecision decision = evaluator.evaluate("turn on lights and lock the door", NAMESPACES);
        assertInstanceOf(ReflexDecision.ComposedExecute.class, decision);
        var ce = (ReflexDecision.ComposedExecute) decision;
        assertEquals(2, ce.clauses().size());
        assertEquals(io.casehub.platform.api.nlp.CompositionMode.UNORDERED, ce.mode());
    }

    @Test
    void composedWithAmbiguousClauseFallsThrough() {
        var intent1 = new AtomicIntent("lights-on", NS, Set.of());
        intentRegistry.register(intent1);

        var r1 = resolved(intent1, 0.99, Map.of());
        var ambig = new IntentResolution.Ambiguous(List.of(
                resolved(new AtomicIntent("a", NS, Set.of()), 0.8, Map.of()),
                resolved(new AtomicIntent("b", NS, Set.of()), 0.75, Map.of())));
        var composed = new IntentResolution.Composed(
                List.of(new io.casehub.platform.api.nlp.ClauseResolution("turn on lights", r1),
                        new io.casehub.platform.api.nlp.ClauseResolution("do something", ambig)),
                io.casehub.platform.api.nlp.CompositionMode.UNORDERED);

        normaliser.stub(NS, composed);

        ReflexDecision decision = evaluator.evaluate("turn on lights and do something", NAMESPACES);
        assertInstanceOf(ReflexDecision.Fallthrough.class, decision);
    }

    @Test
    void composedWithEscalateClauseFallsThrough() {
        var intent1 = new AtomicIntent("lights-on", NS, Set.of());
        var intent2 = new AtomicIntent("vague", NS, Set.of());
        intentRegistry.register(intent1);
        intentRegistry.register(intent2);
        toolMappings.register(new ToolMapping("lights-on", NS, "lightsOn", Map.of()));

        var r1 = resolved(intent1, 0.99, Map.of());
        var r2 = resolved(intent2, 0.5, Map.of());
        var composed = new IntentResolution.Composed(
                List.of(new io.casehub.platform.api.nlp.ClauseResolution("turn on lights", r1),
                        new io.casehub.platform.api.nlp.ClauseResolution("do vague thing", r2)),
                io.casehub.platform.api.nlp.CompositionMode.SEQUENTIAL);

        normaliser.stub(NS, composed);

        ReflexDecision decision = evaluator.evaluate("turn on lights then do vague thing", NAMESPACES);
        assertInstanceOf(ReflexDecision.Fallthrough.class, decision);
    }

    @Test
    void crossNamespaceClauseMerging() {
        var lightsIntent = new AtomicIntent("lights-on", NS, Set.of());
        var musicIntent  = new AtomicIntent("play-music", NS2, Set.of());
        intentRegistry.register(lightsIntent);
        intentRegistry.register(musicIntent);
        toolMappings.register(new ToolMapping("lights-on", NS, "lightsOn", Map.of()));
        toolMappings.register(new ToolMapping("play-music", NS2, "playMusic", Map.of()));

        StubNormaliser crossNs = new StubNormaliser() {
            @Override
            public IntentResolution resolve(String text, String namespace) {
                if (text.equals("turn on lights and play music") && namespace.equals(NS)) {
                    return new IntentResolution.Composed(
                            List.of(new io.casehub.platform.api.nlp.ClauseResolution("turn on lights",
                                                                                     resolved(lightsIntent, 0.95, Map.of())),
                                    new io.casehub.platform.api.nlp.ClauseResolution("play music",
                                                                                     new IntentResolution.Unresolved("play music"))),
                            io.casehub.platform.api.nlp.CompositionMode.UNORDERED);
                }
                if (text.equals("play music") && namespace.equals(NS2)) {
                    return resolved(musicIntent, 0.98, Map.of());
                }
                return new IntentResolution.Unresolved(text);
            }
        };

        var crossEvaluator = new ReflexEvaluator(crossNs, toolMappings, intentRegistry);
        ReflexDecision decision = crossEvaluator.evaluate("turn on lights and play music",
                                                          List.of(NS, NS2));
        assertInstanceOf(ReflexDecision.ComposedExecute.class, decision);
        var ce = (ReflexDecision.ComposedExecute) decision;
        assertEquals(2, ce.clauses().size());
        assertInstanceOf(ReflexDecision.Execute.class, ce.clauses().get(0).decision());
        assertInstanceOf(ReflexDecision.Execute.class, ce.clauses().get(1).decision());
    }


    private static IntentResolution.Resolved resolved(AtomicIntent intent, double score,
                                                       Map<String, String> fields) {
        return new IntentResolution.Resolved(intent, ConfidenceScore.of(score), fields);
    }

    static class StubNormaliser implements IntentNormaliser {
        private final ConcurrentHashMap<String, IntentResolution> stubs = new ConcurrentHashMap<>();

        void stub(String namespace, IntentResolution resolution) {
            stubs.put(namespace, resolution);
        }

        @Override
        public IntentResolution resolve(String text, String namespace) {
            return stubs.getOrDefault(namespace, new IntentResolution.Unresolved(text));
        }
    }

    static class SimpleIntentRegistry implements IntentRegistry {
        private final ConcurrentHashMap<String, AtomicIntent> intents = new ConcurrentHashMap<>();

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
            return intents.values().stream()
                    .filter(i -> i.namespace().equals(namespace))
                    .collect(Collectors.toUnmodifiableSet());
        }
    }
}
