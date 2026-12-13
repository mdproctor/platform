package io.casehub.platform.nlp.intent;

import io.casehub.platform.api.nlp.AtomicIntent;
import io.casehub.platform.api.nlp.BandAdjuster;
import io.casehub.platform.api.nlp.ConfidenceScore;
import io.casehub.platform.api.nlp.IntentResolution;
import io.casehub.platform.api.nlp.ToolMapping;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static io.casehub.platform.api.nlp.ConfidenceScore.ConfidenceBand.AUTO_EXECUTE;
import static io.casehub.platform.api.nlp.ConfidenceScore.ConfidenceBand.CONFIRM;
import static io.casehub.platform.api.nlp.ConfidenceScore.ConfidenceBand.ESCALATE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

class ReflexEvaluatorBandAdjusterTest {

    private static final String NS = "test:ns";
    private static final String PRINCIPAL = "user-1";
    private static final List<String> NAMESPACES = List.of(NS);

    private ReflexEvaluatorTest.StubNormaliser normaliser;
    private InMemoryToolMappingRegistry toolMappings;
    private ReflexEvaluatorTest.SimpleIntentRegistry intentRegistry;

    @BeforeEach
    void setUp() {
        normaliser = new ReflexEvaluatorTest.StubNormaliser();
        toolMappings = new InMemoryToolMappingRegistry();
        intentRegistry = new ReflexEvaluatorTest.SimpleIntentRegistry();
    }

    @Test
    void identityAdjusterPreservesOriginalBand() {
        var intent = new AtomicIntent("greet", NS, Set.of());
        intentRegistry.register(intent);
        toolMappings.register(new ToolMapping("greet", NS, "say_hello", Map.of()));
        normaliser.stub(NS, resolved(intent, 0.98, Map.of()));

        var evaluator = new ReflexEvaluator(normaliser, toolMappings, intentRegistry,
                (fields, ctx) -> fields, BandAdjuster.identity());

        ReflexDecision decision = evaluator.evaluate("hello", NAMESPACES, List.of(), PRINCIPAL);

        assertInstanceOf(ReflexDecision.Execute.class, decision);
    }

    @Test
    void adjusterDemotesAutoExecuteToConfirm() {
        var intent = new AtomicIntent("transfer", NS, Set.of("amount"));
        intentRegistry.register(intent);
        toolMappings.register(new ToolMapping("transfer", NS, "do_transfer", Map.of()));
        normaliser.stub(NS, resolved(intent, 0.98, Map.of("amount", "500")));

        BandAdjuster demoteAlways = (band, ctx) -> CONFIRM;
        var evaluator = new ReflexEvaluator(normaliser, toolMappings, intentRegistry,
                (fields, ctx) -> fields, demoteAlways);

        ReflexDecision decision = evaluator.evaluate("transfer 500", NAMESPACES, List.of(), PRINCIPAL);

        assertInstanceOf(ReflexDecision.Confirm.class, decision);
        assertEquals("transfer", ((ReflexDecision.Confirm) decision).resolved().intent().name());
    }

    @Test
    void adjusterPromotesConfirmToAutoExecute() {
        var intent = new AtomicIntent("greet", NS, Set.of());
        intentRegistry.register(intent);
        toolMappings.register(new ToolMapping("greet", NS, "say_hello", Map.of()));
        normaliser.stub(NS, resolved(intent, 0.85, Map.of()));

        BandAdjuster promoteAlways = (band, ctx) -> AUTO_EXECUTE;
        var evaluator = new ReflexEvaluator(normaliser, toolMappings, intentRegistry,
                (fields, ctx) -> fields, promoteAlways);

        ReflexDecision decision = evaluator.evaluate("hello", NAMESPACES, List.of(), PRINCIPAL);

        assertInstanceOf(ReflexDecision.Execute.class, decision);
    }

    @Test
    void adjusterEscalatesCausesNullAndFallthrough() {
        var intent = new AtomicIntent("greet", NS, Set.of());
        intentRegistry.register(intent);
        normaliser.stub(NS, resolved(intent, 0.98, Map.of()));

        BandAdjuster escalateAlways = (band, ctx) -> ESCALATE;
        var evaluator = new ReflexEvaluator(normaliser, toolMappings, intentRegistry,
                (fields, ctx) -> fields, escalateAlways);

        ReflexDecision decision = evaluator.evaluate("hello", NAMESPACES, List.of(), PRINCIPAL);

        assertInstanceOf(ReflexDecision.Fallthrough.class, decision);
    }

    @Test
    void evaluateWithoutPrincipalIdBypassesAdjuster() {
        var intent = new AtomicIntent("greet", NS, Set.of());
        intentRegistry.register(intent);
        toolMappings.register(new ToolMapping("greet", NS, "say_hello", Map.of()));
        normaliser.stub(NS, resolved(intent, 0.98, Map.of()));

        BandAdjuster shouldNotBeCalled = (band, ctx) -> {
            throw new AssertionError("adjuster should not be called without principalId");
        };
        var evaluator = new ReflexEvaluator(normaliser, toolMappings, intentRegistry,
                (fields, ctx) -> fields, shouldNotBeCalled);

        ReflexDecision decision = evaluator.evaluate("hello", NAMESPACES, List.of());

        assertInstanceOf(ReflexDecision.Execute.class, decision);
    }

    @Test
    void adjustedBandDoesNotChangeConfidenceScoreItself() {
        var intent = new AtomicIntent("transfer", NS, Set.of("amount"));
        intentRegistry.register(intent);
        toolMappings.register(new ToolMapping("transfer", NS, "do_transfer", Map.of()));
        normaliser.stub(NS, resolved(intent, 0.85, Map.of("amount", "500")));

        BandAdjuster promoteAlways = (band, ctx) -> AUTO_EXECUTE;
        var evaluator = new ReflexEvaluator(normaliser, toolMappings, intentRegistry,
                (fields, ctx) -> fields, promoteAlways);

        ReflexDecision decision = evaluator.evaluate("transfer 500", NAMESPACES, List.of(), PRINCIPAL);

        var exec = assertInstanceOf(ReflexDecision.Execute.class, decision);
        assertEquals(CONFIRM, exec.resolved().confidence().band());
        assertEquals(0.85, exec.resolved().confidence().score(), 0.001);
    }

    @Test
    void adjusterReceivesCorrectArguments() {
        var intent = new AtomicIntent("transfer", NS, Set.of());
        intentRegistry.register(intent);
        toolMappings.register(new ToolMapping("transfer", NS, "do_transfer", Map.of()));
        normaliser.stub(NS, resolved(intent, 0.98, Map.of()));

        BandAdjuster capturer = (band, ctx) -> {
            assertEquals(AUTO_EXECUTE, band);
            assertEquals(PRINCIPAL, ctx.principalId());
            assertEquals("transfer", ctx.intentName());
            assertEquals(NS, ctx.namespace());
            return band;
        };
        var evaluator = new ReflexEvaluator(normaliser, toolMappings, intentRegistry,
                (fields, ctx) -> fields, capturer);

        evaluator.evaluate("do transfer", NAMESPACES, List.of(), PRINCIPAL);
    }

    @Test
    void perPrincipalCalibrationRescoredBeforeBandAdjuster() {
        var intent = new AtomicIntent("transfer", NS, Set.of("amount"));
        intentRegistry.register(intent);
        toolMappings.register(new ToolMapping("transfer", NS, "do_transfer", Map.of()));
        normaliser.stub(NS, resolved(intent, 0.92, Map.of("amount", "500")));

        var calibrationStore = new AdaptiveCalibrationStore(
                new io.casehub.platform.nlp.InMemoryCalibrationCounterStore());
        for (int i = 0; i < 100; i++) {
            calibrationStore.recordOutcome(NS, PRINCIPAL, AUTO_EXECUTE, false);
        }

        var evaluator = new ReflexEvaluator(normaliser, toolMappings, intentRegistry,
                                            (fields, ctx) -> fields, BandAdjuster.identity(), calibrationStore);

        ReflexDecision decision = evaluator.evaluate("transfer 500", NAMESPACES, List.of(), PRINCIPAL);

        assertInstanceOf(ReflexDecision.Confirm.class, decision);
    }

    @Test
    void noCalibrationStoreUsesNamespaceDefaultBand() {
        var intent = new AtomicIntent("greet", NS, Set.of());
        intentRegistry.register(intent);
        toolMappings.register(new ToolMapping("greet", NS, "say_hello", Map.of()));
        normaliser.stub(NS, resolved(intent, 0.98, Map.of()));

        var evaluator = new ReflexEvaluator(normaliser, toolMappings, intentRegistry,
                                            (fields, ctx) -> fields, BandAdjuster.identity(), null);

        ReflexDecision decision = evaluator.evaluate("hello", NAMESPACES, List.of(), PRINCIPAL);

        assertInstanceOf(ReflexDecision.Execute.class, decision);
    }

    @Test
    void perPrincipalCalibrationDoesNotAffectOtherPrincipals() {
        var intent = new AtomicIntent("greet", NS, Set.of());
        intentRegistry.register(intent);
        toolMappings.register(new ToolMapping("greet", NS, "say_hello", Map.of()));
        normaliser.stub(NS, resolved(intent, 0.98, Map.of()));

        var calibrationStore = new AdaptiveCalibrationStore(
                new io.casehub.platform.nlp.InMemoryCalibrationCounterStore());
        for (int i = 0; i < 100; i++) {
            calibrationStore.recordOutcome(NS, "other-user", AUTO_EXECUTE, false);
        }

        var evaluator = new ReflexEvaluator(normaliser, toolMappings, intentRegistry,
                                            (fields, ctx) -> fields, BandAdjuster.identity(), calibrationStore);

        ReflexDecision decision = evaluator.evaluate("hello", NAMESPACES, List.of(), PRINCIPAL);

        assertInstanceOf(ReflexDecision.Execute.class, decision);
    }


    private static IntentResolution.Resolved resolved(AtomicIntent intent, double score,
                                                       Map<String, String> fields) {
        return new IntentResolution.Resolved(intent, ConfidenceScore.of(score), fields);
    }
}
