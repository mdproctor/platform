package io.casehub.platform.nlp.intent;

import io.casehub.platform.agent.AgentEvent;
import io.casehub.platform.agent.AgentSession;
import io.casehub.platform.api.nlp.ResolutionTrace;
import io.casehub.platform.agent.react.ToolExecutor;
import io.casehub.platform.api.nlp.AtomicIntent;
import io.casehub.platform.api.nlp.ConfidenceScore;
import io.casehub.platform.api.nlp.IntentNormaliser;
import io.casehub.platform.api.nlp.IntentResolution;
import io.casehub.platform.api.nlp.ToolMapping;
import io.smallrye.mutiny.Multi;
import io.smallrye.mutiny.Uni;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class ReflexAgentSessionTest {

    private static final String NS = "household:finance";
    private static final List<String> NAMESPACES = List.of(NS);

    private ReflexEvaluatorTest.StubNormaliser normaliser;
    private InMemoryToolMappingRegistry toolMappings;
    private ReflexEvaluator evaluator;
    private RecordingAgentSession delegateSession;

    @BeforeEach
    void setUp() {
        normaliser = new ReflexEvaluatorTest.StubNormaliser();
        toolMappings = new InMemoryToolMappingRegistry();
        var intentRegistry = new ReflexEvaluatorTest.SimpleIntentRegistry();
        evaluator = new ReflexEvaluator(normaliser, toolMappings, intentRegistry);
        delegateSession = new RecordingAgentSession();
    }

    @Test
    void executeWithToolExecutorEmitsReflexEvents() {
        normaliser.stub(NS, new IntentResolution.Resolved(
                new AtomicIntent("check-balance", NS, Set.of()),
                ConfidenceScore.of(0.98),
                Map.of("accountId", "123")));

        toolMappings.register(new ToolMapping("check-balance", NS, "get_balance", Map.of()));

        ToolExecutor executor = (name, argsJson) -> "Your balance is $4,230";

        var session = new ReflexAgentSession(delegateSession, evaluator, NAMESPACES, executor);

        List<AgentEvent> events = session.query("check my balance")
                .collect().asList().await().atMost(Duration.ofSeconds(5));

        assertThat(events).hasSize(3);
        assertThat(events.get(0)).isInstanceOf(AgentEvent.TextDelta.class);
        assertThat(((AgentEvent.TextDelta) events.get(0)).text()).isEqualTo("Your balance is $4,230");

        assertThat(events.get(1)).isInstanceOf(AgentEvent.ReflexResolved.class);
        var resolved = (AgentEvent.ReflexResolved) events.get(1);
        assertThat(resolved.toolName()).isEqualTo("get_balance");
        assertThat(resolved.namespace()).isEqualTo(NS);
        assertThat(resolved.intentName()).isEqualTo("check-balance");
        assertThat(resolved.score()).isEqualTo(0.98);

        assertThat(events.get(2)).isInstanceOf(AgentEvent.InvocationComplete.class);
        var complete = (AgentEvent.InvocationComplete) events.get(2);
        assertThat(complete.inputTokens()).isZero();
        assertThat(complete.backendKey()).isEqualTo("reflex");
    }

    @Test
    void executeWithToolExecutorInjectsTrace() {
        normaliser.stub(NS, new IntentResolution.Resolved(
                new AtomicIntent("check-balance", NS, Set.of()),
                ConfidenceScore.of(0.98),
                Map.of("accountId", "123")));

        toolMappings.register(new ToolMapping("check-balance", NS, "get_balance", Map.of()));

        ToolExecutor executor = (name, argsJson) -> "Balance: $4,230";

        var session = new ReflexAgentSession(delegateSession, evaluator, NAMESPACES, executor);
        session.query("check my balance").collect().asList().await().atMost(Duration.ofSeconds(5));

        assertThat(delegateSession.injectedTraces).hasSize(1);
        ResolutionTrace trace = delegateSession.injectedTraces.get(0);
        assertThat(trace.action()).isEqualTo("check-balance");
        assertThat(trace.namespace()).isEqualTo(NS);
        assertThat(trace.outcome()).isEqualTo("Balance: $4,230");
    }

    @Test
    void executeWithoutToolExecutorDelegatesToLlm() {
        normaliser.stub(NS, new IntentResolution.Resolved(
                new AtomicIntent("check-balance", NS, Set.of()),
                ConfidenceScore.of(0.98),
                Map.of()));

        toolMappings.register(new ToolMapping("check-balance", NS, "get_balance", Map.of()));

        var session = new ReflexAgentSession(delegateSession, evaluator, NAMESPACES, null);

        List<AgentEvent> events = session.query("check my balance")
                .collect().asList().await().atMost(Duration.ofSeconds(5));

        assertThat(delegateSession.queryCount).isEqualTo(1);
        assertThat(events).hasSize(1);
        assertThat(((AgentEvent.TextDelta) events.get(0)).text()).isEqualTo("delegate-response");
    }

    @Test
    void confirmDecisionDelegatesToLlm() {
        normaliser.stub(NS, new IntentResolution.Resolved(
                new AtomicIntent("transfer", NS, Set.of()),
                ConfidenceScore.of(0.88),
                Map.of()));

        var session = new ReflexAgentSession(delegateSession, evaluator, NAMESPACES,
                (name, args) -> "executed");

        List<AgentEvent> events = session.query("transfer funds")
                .collect().asList().await().atMost(Duration.ofSeconds(5));

        assertThat(delegateSession.queryCount).isEqualTo(1);
        assertThat(events).hasSize(1);
        assertThat(((AgentEvent.TextDelta) events.get(0)).text()).isEqualTo("delegate-response");
    }

    @Test
    void fallthroughDelegatesToLlm() {
        normaliser.stub(NS, new IntentResolution.Unresolved("what is the weather"));

        var session = new ReflexAgentSession(delegateSession, evaluator, NAMESPACES,
                (name, args) -> "executed");

        List<AgentEvent> events = session.query("what is the weather")
                .collect().asList().await().atMost(Duration.ofSeconds(5));

        assertThat(delegateSession.queryCount).isEqualTo(1);
    }

    @Test
    void ambiguousDelegatesToLlm() {
        normaliser.stub(NS, new IntentResolution.Ambiguous(List.of(
                new IntentResolution.Resolved(
                        new AtomicIntent("check-balance", NS, Set.of()),
                        ConfidenceScore.of(0.7), Map.of()),
                new IntentResolution.Resolved(
                        new AtomicIntent("show-transactions", NS, Set.of()),
                        ConfidenceScore.of(0.65), Map.of()))));

        var session = new ReflexAgentSession(delegateSession, evaluator, NAMESPACES,
                (name, args) -> "executed");

        session.query("show account").collect().asList().await().atMost(Duration.ofSeconds(5));

        assertThat(delegateSession.queryCount).isEqualTo(1);
    }

    @Test
    void closeDelegatesToDelegate() {
        var session = new ReflexAgentSession(delegateSession, evaluator, NAMESPACES, null);
        session.close(Duration.ofSeconds(5));
        assertThat(delegateSession.closed).isTrue();
    }

    @Test
    void clearDelegatesToDelegate() {
        var session = new ReflexAgentSession(delegateSession, evaluator, NAMESPACES, null);
        session.clear();
        assertThat(delegateSession.cleared).isTrue();
    }

    @Test
    void injectDelegatesToDelegate() {
        var session = new ReflexAgentSession(delegateSession, evaluator, NAMESPACES, null);
        var trace = new ResolutionTrace("test", "ns", Map.of(), "result");
        session.inject(trace);
        assertThat(delegateSession.injectedTraces).containsExactly(trace);
    }

    @Test
    void fieldMappingsAppliedBeforeExecution() {
        normaliser.stub(NS, new IntentResolution.Resolved(
                new AtomicIntent("check-balance", NS, Set.of()),
                ConfidenceScore.of(0.98),
                Map.of("accountId", "savings-001")));

        toolMappings.register(new ToolMapping("check-balance", NS, "get_balance",
                Map.of("accountId", "account_identifier")));

        var capturedArgs = new ArrayList<String>();
        ToolExecutor executor = (name, argsJson) -> {
            capturedArgs.add(argsJson);
            return "done";
        };

        var session = new ReflexAgentSession(delegateSession, evaluator, NAMESPACES, executor);
        session.query("check balance").collect().asList().await().atMost(Duration.ofSeconds(5));

        assertThat(capturedArgs).hasSize(1);
        assertThat(capturedArgs.get(0)).contains("account_identifier");
        assertThat(capturedArgs.get(0)).contains("savings-001");
    }

    @Test
    void traceAccumulatesAcrossTurns() {
        var balanceIntent = new AtomicIntent("check-balance", NS, Set.of());
        toolMappings.register(new ToolMapping("check-balance", NS, "get_balance", Map.of()));
        normaliser.stub(NS, new IntentResolution.Resolved(
                balanceIntent, ConfidenceScore.of(0.98), Map.of("accountId", "123")));

        ToolExecutor executor = (name, argsJson) -> "Balance: $4,230";
        var session = new ReflexAgentSession(delegateSession, evaluator, NAMESPACES, executor);

        session.query("check my balance").collect().asList().await().atMost(Duration.ofSeconds(5));

        var transferIntent = new AtomicIntent("transfer", NS, Set.of("amount"));
        toolMappings.register(new ToolMapping("transfer", NS, "do_transfer", Map.of()));
        normaliser.stub(NS, new IntentResolution.Resolved(
                transferIntent, ConfidenceScore.of(0.98), Map.of("amount", "500")));

        session.query("transfer 500").collect().asList().await().atMost(Duration.ofSeconds(5));

        assertThat(delegateSession.injectedTraces).hasSize(2);
        assertThat(delegateSession.injectedTraces.get(0).action()).isEqualTo("check-balance");
        assertThat(delegateSession.injectedTraces.get(1).action()).isEqualTo("transfer");
    }

    @Test
    void clearResetsAccumulatedTraces() {
        var contextCapture = new java.util.concurrent.atomic.AtomicReference<List<ResolutionTrace>>();

        var intentRegistry = new ReflexEvaluatorTest.SimpleIntentRegistry();
        var contextEvaluator = new ReflexEvaluator(normaliser, toolMappings, intentRegistry,
                (fields, context) -> { contextCapture.set(List.copyOf(context)); return fields; });

        var intent = new AtomicIntent("check-balance", NS, Set.of());
        intentRegistry.register(intent);
        toolMappings.register(new ToolMapping("check-balance", NS, "get_balance", Map.of()));
        normaliser.stub(NS, new IntentResolution.Resolved(
                intent, ConfidenceScore.of(0.98), Map.of()));

        ToolExecutor executor = (name, argsJson) -> "done";
        var session = new ReflexAgentSession(delegateSession, contextEvaluator, NAMESPACES, executor);

        session.query("check balance").collect().asList().await().atMost(Duration.ofSeconds(5));
        assertThat(delegateSession.injectedTraces).hasSize(1);

        session.query("check balance again").collect().asList().await().atMost(Duration.ofSeconds(5));
        assertThat(contextCapture.get()).hasSize(1);

        session.clear();
        assertThat(delegateSession.cleared).isTrue();

        session.query("check balance after clear").collect().asList().await().atMost(Duration.ofSeconds(5));
        assertThat(contextCapture.get()).isEmpty();
    }

    static class RecordingAgentSession implements AgentSession {
        int queryCount = 0;
        boolean closed = false;
        boolean cleared = false;
        final List<ResolutionTrace> injectedTraces = new ArrayList<>();

        @Override
        public Multi<AgentEvent> query(String prompt) {
            queryCount++;
            return Multi.createFrom().item(new AgentEvent.TextDelta("delegate-response"));
        }

        @Override
        public Uni<Void> interrupt() {
            return Uni.createFrom().voidItem();
        }

        @Override
        public void close(Duration maxWait) {
            closed = true;
        }

        @Override
        public void clear() {
            cleared = true;
        }

        @Override
        public void inject(ResolutionTrace trace) {
            injectedTraces.add(trace);
        }
    }
}
