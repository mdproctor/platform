package io.casehub.platform.nlp.intent;

import io.casehub.platform.api.nlp.AtomicIntent;
import io.casehub.platform.api.nlp.IntentRegistry;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.assertj.core.api.Assertions.*;

class CompositionBeansTest {

    private static final IntentRegistry STUB_REGISTRY = new IntentRegistry() {
        @Override public void register(AtomicIntent intent) {}
        @Override public Optional<AtomicIntent> resolve(String n, String ns) { return Optional.empty(); }
        @Override public Set<AtomicIntent> allIntents(String ns) { return Set.of(); }
    };

    @Test
    void producesValidatorWithAllDependencies() {
        CompositionEvaluator.LlmInvoker llmInvoker = (sys, usr, t) -> "{}";

        var validator = CompositionBeans.createValidator(
            STUB_REGISTRY, new StubTemplateRegistry(), 0.7, llmInvoker);

        assertThat(validator).isNotNull();
    }

    @Test
    void producesValidatorWithNullLlmWhenAgentProviderAbsent() {
        var validator = CompositionBeans.createValidator(
            STUB_REGISTRY, new StubTemplateRegistry(), 0.7, null);

        assertThat(validator).isNotNull();
    }
}
