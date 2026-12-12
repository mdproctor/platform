package io.casehub.platform.nlp.intent;

import io.casehub.platform.api.nlp.AtomicIntent;
import io.casehub.platform.api.nlp.ConfidenceScore;
import io.casehub.platform.api.nlp.IntentResolution;
import io.casehub.platform.api.nlp.ResolutionTrace;
import io.casehub.platform.api.nlp.ToolMapping;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class MultiTurnResolutionIntegrationTest {

    private static final String NS = "banking";
    private static final List<String> NAMESPACES = List.of(NS);

    @Test
    void fullMultiTurnScenario_checkBalanceThenTransferHalf() {
        var normaliser = new ReflexEvaluatorTest.StubNormaliser();
        var toolMappings = new InMemoryToolMappingRegistry();
        var intentRegistry = new ReflexEvaluatorTest.SimpleIntentRegistry();

        var checkBalanceIntent = new AtomicIntent("check-balance", NS, Set.of("accountId"));
        intentRegistry.register(checkBalanceIntent);
        toolMappings.register(new ToolMapping("check-balance", NS, "get_balance", Map.of()));

        var transferIntent = new AtomicIntent("transfer", NS, Set.of("amount", "toAccountId", "fromAccountId"));
        intentRegistry.register(transferIntent);
        toolMappings.register(new ToolMapping("transfer", NS, "do_transfer", Map.of()));

        var resolver = new TraceParameterResolver(
                namespace -> Map.of("accountId", "fromAccountId"));

        var evaluator = new ReflexEvaluator(normaliser, toolMappings, intentRegistry, resolver);

        // --- Turn 1: check balance ---
        normaliser.stub(NS, new IntentResolution.Resolved(
                checkBalanceIntent, ConfidenceScore.of(0.98),
                Map.of("accountId", "123")));

        ReflexDecision turn1 = evaluator.evaluate("check my balance", NAMESPACES);
        assertThat(turn1).isInstanceOf(ReflexDecision.Execute.class);

        var exec1 = (ReflexDecision.Execute) turn1;
        assertThat(exec1.toolMapping().toolName()).isEqualTo("get_balance");

        var trace1 = new ResolutionTrace("check-balance", NS,
                Map.of("accountId", "123", "balance", "4230"),
                "Balance: $4,230");

        // --- Turn 2: transfer half to savings ---
        normaliser.stub(NS, new IntentResolution.Resolved(
                transferIntent, ConfidenceScore.of(0.98),
                Map.of("amount", "half", "toAccountId", "savings")));

        ReflexDecision turn2 = evaluator.evaluate("transfer half to savings",
                NAMESPACES, List.of(trace1));

        assertThat(turn2).isInstanceOf(ReflexDecision.Execute.class);

        var exec2 = (ReflexDecision.Execute) turn2;
        assertThat(exec2.toolMapping().toolName()).isEqualTo("do_transfer");
        assertThat(exec2.resolved().extractedFields().get("amount")).isEqualTo("2115");
        assertThat(exec2.resolved().extractedFields().get("toAccountId")).isEqualTo("savings");
        assertThat(exec2.resolved().extractedFields().get("fromAccountId")).isEqualTo("123");
    }

    @Test
    void noContextFallsThrough_incompleteParameters() {
        var normaliser = new ReflexEvaluatorTest.StubNormaliser();
        var toolMappings = new InMemoryToolMappingRegistry();
        var intentRegistry = new ReflexEvaluatorTest.SimpleIntentRegistry();

        var transferIntent = new AtomicIntent("transfer", NS, Set.of("amount", "toAccountId", "fromAccountId"));
        intentRegistry.register(transferIntent);
        toolMappings.register(new ToolMapping("transfer", NS, "do_transfer", Map.of()));

        var resolver = new TraceParameterResolver(namespace -> Map.of());
        var evaluator = new ReflexEvaluator(normaliser, toolMappings, intentRegistry, resolver);

        normaliser.stub(NS, new IntentResolution.Resolved(
                transferIntent, ConfidenceScore.of(0.98),
                Map.of("toAccountId", "savings")));

        ReflexDecision decision = evaluator.evaluate("transfer half to savings", NAMESPACES);

        assertThat(decision).isInstanceOf(ReflexDecision.Fallthrough.class);
    }

    @Test
    void threePhasesPipelineCorrectly() {
        var normaliser = new ReflexEvaluatorTest.StubNormaliser();
        var toolMappings = new InMemoryToolMappingRegistry();
        var intentRegistry = new ReflexEvaluatorTest.SimpleIntentRegistry();

        var intent = new AtomicIntent("complex-transfer", NS,
                Set.of("amount", "toAccountId", "fromAccountId"));
        intentRegistry.register(intent);
        toolMappings.register(new ToolMapping("complex-transfer", NS, "do_complex", Map.of()));

        var resolver = new TraceParameterResolver(
                namespace -> Map.of("accountId", "fromAccountId"));

        var evaluator = new ReflexEvaluator(normaliser, toolMappings, intentRegistry, resolver);

        normaliser.stub(NS, new IntentResolution.Resolved(
                intent, ConfidenceScore.of(0.98),
                Map.of("amount", "half", "toAccountId", "the same account")));

        var priorTrace = new ResolutionTrace("check-balance", NS,
                Map.of("accountId", "acc-456", "balance", "1000", "toAccountId", "savings-789"),
                null);

        ReflexDecision decision = evaluator.evaluate("transfer half to same account",
                NAMESPACES, List.of(priorTrace));

        assertThat(decision).isInstanceOf(ReflexDecision.Execute.class);
        var exec = (ReflexDecision.Execute) decision;
        assertThat(exec.resolved().extractedFields().get("amount")).isEqualTo("500");
        assertThat(exec.resolved().extractedFields().get("toAccountId")).isEqualTo("savings-789");
        assertThat(exec.resolved().extractedFields().get("fromAccountId")).isEqualTo("acc-456");
    }
}
