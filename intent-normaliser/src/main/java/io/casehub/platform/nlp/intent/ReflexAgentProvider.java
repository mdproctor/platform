package io.casehub.platform.nlp.intent;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.casehub.platform.agent.AgentEvent;
import io.casehub.platform.agent.AgentProvider;
import io.casehub.platform.agent.AgentSession;
import io.casehub.platform.agent.AgentSessionConfig;
import io.casehub.platform.agent.AgentSessionInit;
import io.casehub.platform.agent.react.ToolExecutor;
import io.smallrye.mutiny.Multi;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.Priority;
import jakarta.decorator.Decorator;
import jakarta.decorator.Delegate;
import jakarta.enterprise.inject.Any;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;

import java.util.List;
import java.util.Map;

@Decorator
@Priority(1500)
public class ReflexAgentProvider implements AgentProvider {

    @Inject @Delegate @Any AgentProvider delegate;
    @Inject Instance<ReflexEvaluator> evaluatorInstance;
    @Inject ReflexConfig config;
    @Inject Instance<ToolExecutor> toolExecutorInstance;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private List<String> namespaces;
    private ReflexEvaluator evaluator;
    private ToolExecutor toolExecutor;

    protected ReflexAgentProvider() {}

    @PostConstruct
    void init() {
        namespaces = config.namespaces().orElse(List.of());
        if (!namespaces.isEmpty() && evaluatorInstance.isResolvable()) {
            evaluator = evaluatorInstance.get();
        }
        if (toolExecutorInstance.isResolvable()) {
            toolExecutor = toolExecutorInstance.get();
        }
    }

    @Override
    public Multi<AgentEvent> invoke(AgentSessionConfig sessionConfig) {
        if (evaluator == null || namespaces.isEmpty()) {
            return delegate.invoke(sessionConfig);
        }

        String userText = sessionConfig.userPrompt();
        if (userText == null || userText.isBlank()) {
            return delegate.invoke(sessionConfig);
        }

        ReflexDecision decision = evaluator.evaluate(userText, namespaces);
        return switch (decision) {
            case ReflexDecision.Execute e -> {
                if (toolExecutor != null) {
                    yield Multi.createFrom().deferred(
                            () -> synthesizeExecutedReflexEvents(e));
                }
                yield delegate.invoke(sessionConfig);
            }
            case ReflexDecision.Fallthrough f -> delegate.invoke(sessionConfig);
            case ReflexDecision.Confirm c -> delegate.invoke(sessionConfig);
            case ReflexDecision.Ambiguous a -> delegate.invoke(sessionConfig);
        };
    }

    @Override
    public AgentSession openSession(AgentSessionInit init) {
        if (evaluator == null || namespaces.isEmpty()) {
            return delegate.openSession(init);
        }

        return new ReflexAgentSession(
                delegate.openSession(init), evaluator, namespaces, toolExecutor);
    }

    private Multi<AgentEvent> synthesizeExecutedReflexEvents(ReflexDecision.Execute e) {
        String argsJson = toJson(e.toolMapping().mapFields(e.resolved().extractedFields()));
        long start = System.nanoTime();
        String toolResult = toolExecutor.execute(e.toolMapping().toolName(), argsJson);
        long durationMs = (System.nanoTime() - start) / 1_000_000;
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

    private String toJson(Map<String, String> fields) {
        try {
            return objectMapper.writeValueAsString(fields);
        } catch (JsonProcessingException e) {
            return "{}";
        }
    }
}
