package io.casehub.platform.nlp.intent;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.casehub.platform.agent.AgentEvent;
import io.casehub.platform.agent.AgentSession;
import io.casehub.platform.agent.ResponseFormat;
import io.casehub.platform.api.nlp.ResolutionTrace;
import io.casehub.platform.agent.react.ToolExecutor;
import io.smallrye.mutiny.Multi;
import io.smallrye.mutiny.Uni;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

class ReflexAgentSession implements AgentSession {

    private final AgentSession delegate;
    private final ReflexEvaluator evaluator;
    private final List<String> namespaces;
    private final ToolExecutor toolExecutor;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final List<ResolutionTrace> traces = new ArrayList<>();

    ReflexAgentSession(AgentSession delegate, ReflexEvaluator evaluator,
                       List<String> namespaces, ToolExecutor toolExecutor) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
        this.evaluator = Objects.requireNonNull(evaluator, "evaluator");
        this.namespaces = List.copyOf(Objects.requireNonNull(namespaces, "namespaces"));
        this.toolExecutor = toolExecutor;
    }

    @Override
    public Multi<AgentEvent> query(String prompt) {
        ReflexDecision decision = evaluator.evaluate(prompt, namespaces, traces);
        return switch (decision) {
            case ReflexDecision.Execute e -> {
                if (toolExecutor != null) {
                    yield Multi.createFrom().deferred(() -> executeAndTrace(e));
                }
                yield delegate.query(prompt);
            }
            case ReflexDecision.Fallthrough f -> delegate.query(prompt);
            case ReflexDecision.Confirm c -> delegate.query(prompt);
            case ReflexDecision.Ambiguous a -> delegate.query(prompt);
        };
    }

    @Override
    public Multi<AgentEvent> query(String prompt, ResponseFormat responseFormat) {
        ReflexDecision decision = evaluator.evaluate(prompt, namespaces, traces);
        return switch (decision) {
            case ReflexDecision.Execute e -> {
                if (toolExecutor != null) {
                    yield Multi.createFrom().deferred(() -> executeAndTrace(e));
                }
                yield delegate.query(prompt, responseFormat);
            }
            case ReflexDecision.Fallthrough f -> delegate.query(prompt, responseFormat);
            case ReflexDecision.Confirm c -> delegate.query(prompt, responseFormat);
            case ReflexDecision.Ambiguous a -> delegate.query(prompt, responseFormat);
        };
    }

    private Multi<AgentEvent> executeAndTrace(ReflexDecision.Execute e) {
        String argsJson = toJson(e.toolMapping().mapFields(e.resolved().extractedFields()));
        long start = System.nanoTime();
        String toolResult = toolExecutor.execute(e.toolMapping().toolName(), argsJson);
        long durationMs = (System.nanoTime() - start) / 1_000_000;

        var trace = new ResolutionTrace(
                e.resolved().intent().name(),
                e.resolved().intent().namespace(),
                e.resolved().extractedFields(),
                toolResult);

        traces.add(trace);
        delegate.inject(trace);

        return Multi.createFrom().items(
                new AgentEvent.TextDelta(toolResult),
                new AgentEvent.ReflexResolved(
                        e.toolMapping().toolName(), argsJson,
                        e.resolved().intent().namespace(),
                        e.resolved().intent().name(),
                        e.resolved().confidence().score()),
                new AgentEvent.InvocationComplete(
                        0, 0, 0, 0, 0, 0.0,
                        durationMs, 0, null, 1, false, "reflex", "default"));
    }

    @Override
    public Uni<Void> interrupt() {
        return delegate.interrupt();
    }

    @Override
    public void close(Duration maxWait) {
        delegate.close(maxWait);
    }

    @Override
    public void clear() {
        traces.clear();
        delegate.clear();
    }

    // Forwarded to delegate only — does not accumulate locally for parameter resolution.
    @Override
    public void inject(ResolutionTrace trace) {
        delegate.inject(trace);
    }

    private String toJson(Map<String, String> fields) {
        try {
            return objectMapper.writeValueAsString(fields);
        } catch (JsonProcessingException e) {
            return "{}";
        }
    }
}
