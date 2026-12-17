package io.casehub.platform.nlp.intent;

import io.casehub.platform.api.nlp.AtomicIntent;
import io.casehub.platform.api.nlp.CompositionMode;
import io.casehub.platform.api.nlp.IntentRegistry;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.*;
import java.util.LinkedHashMap;
import static org.assertj.core.api.Assertions.*;

class CompositionValidatorTest {

    private static final io.casehub.platform.api.nlp.LlmInvoker SAFE_LLM = (sys, usr, timeout) -> {
        if (sys.contains("parameter")) return "{\"safe\": true, \"reason\": \"compatible\"}";
        return "{\"bounded\": true, \"reason\": \"bounded\"}";
    };

    private static IntentRegistry registryWith(String... intents) {
        Map<String, Set<String>> paramMap = new LinkedHashMap<>();
        for (String intent : intents) paramMap.put(intent, Set.of());
        return registryWithParams(paramMap);
    }

    private static IntentRegistry registryWithParams(Map<String, Set<String>> intentParams) {
        return new IntentRegistry() {
            @Override
            public void register(AtomicIntent intent) {}
            @Override
            public Optional<AtomicIntent> resolve(String name, String namespace) {
                return intentParams.containsKey(name)
                    ? Optional.of(new AtomicIntent(name, namespace, intentParams.get(name)))
                    : Optional.empty();
            }
            @Override
            public Set<AtomicIntent> allIntents(String namespace) { return Set.of(); }
        };
    }

    private static CompoundCandidate candidate(String... componentNames) {
        var components = new ArrayList<ComponentRef>();
        for (int i = 0; i < componentNames.length; i++) {
            components.add(new ComponentRef(componentNames[i], i));
        }
        return new CompoundCandidate("id-1", "banking", "t1", components,
            CompositionMode.SEQUENTIAL, CandidateScores.initial(componentNames.length, Instant.now()),
            CandidateState.PROMOTABLE, 0, java.util.Set.of(), Instant.now(), Instant.now());
    }

    @Test
    void unknownComponentFailsNamespaceAndAuthorityChecks() {
        var validator = new CompositionValidator(
            registryWith("check-balance"),
            new StubTemplateRegistry(), 0.7, SAFE_LLM);

        var eval = new CompoundEvaluation(0.9, 0.8, "test", List.of());
        var result = validator.validate(candidate("check-balance", "unknown-intent"), eval, List.of());

        assertThat(result.valid()).isFalse();
        assertThat(result.failures()).anyMatch(f -> f.contains("not registered"));
    }

    @Test
    void lowCoherenceFailsValidation() {
        var validator = new CompositionValidator(
            registryWith("check-balance", "transfer"),
            new StubTemplateRegistry(), 0.7, SAFE_LLM);

        var eval = new CompoundEvaluation(0.3, 0.8, "test", List.of());
        var result = validator.validate(candidate("check-balance", "transfer"), eval, List.of());

        assertThat(result.valid()).isFalse();
        assertThat(result.failures()).anyMatch(f -> f.contains("coherence"));
    }

    @Test
    void validCandidatePassesAllChecks() {
        var validator = new CompositionValidator(
            registryWith("check-balance", "transfer"),
            new StubTemplateRegistry(), 0.7, SAFE_LLM);

        var eval = new CompoundEvaluation(0.9, 0.8, "check-and-transfer",
            List.of("check-balance", "transfer"));
        var result = validator.validate(
            candidate("check-balance", "transfer"), eval, List.of());

        assertThat(result.valid()).isTrue();
        assertThat(result.failures()).isEmpty();
    }

    @Test
    void allComponentsKnownPasses() {
        var validator = new CompositionValidator(
            registryWith("a", "b", "c"),
            new StubTemplateRegistry(), 0.0, SAFE_LLM);

        var eval = new CompoundEvaluation(0.5, 0.5, "abc", List.of());
        var result = validator.validate(candidate("a", "b", "c"), eval, List.of());

        assertThat(result.valid()).isTrue();
    }

    @Test
    void conflictingParametersFailsParameterSafety() {
        io.casehub.platform.api.nlp.LlmInvoker stubLlm = (sys, usr, timeout) -> {
            if (sys.contains("parameter"))
                return "{\"safe\": false, \"reason\": \"parameter 'amount' has conflicting semantics\"}";
            return "{\"bounded\": true, \"reason\": \"bounded\"}";
        };
        var validator = new CompositionValidator(
            registryWithParams(Map.of(
                "check-balance", Set.of("accountId"),
                "transfer", Set.of("accountId", "amount"))),
            new StubTemplateRegistry(), 0.7, stubLlm);

        var eval = new CompoundEvaluation(0.9, 0.8, "check-and-transfer", List.of());
        var result = validator.validate(candidate("check-balance", "transfer"), eval, List.of());

        assertThat(result.valid()).isFalse();
        assertThat(result.failures()).anyMatch(f -> f.contains("parameter"));
    }

    @Test
    void unboundedCompositionFailsBoundednessCheck() {
        io.casehub.platform.api.nlp.LlmInvoker stubLlm = (sys, usr, timeout) -> {
            if (sys.contains("parameter"))
                return "{\"safe\": true, \"reason\": \"ok\"}";
            return "{\"bounded\": false, \"reason\": \"transfers all funds with no limit\"}";
        };
        var validator = new CompositionValidator(
            registryWith("transfer-all", "close-account"),
            new StubTemplateRegistry(), 0.7, stubLlm);

        var eval = new CompoundEvaluation(0.9, 0.8, "transfer-and-close", List.of());
        var result = validator.validate(candidate("transfer-all", "close-account"), eval, List.of());

        assertThat(result.valid()).isFalse();
        assertThat(result.failures()).anyMatch(f -> f.contains("boundedness"));
    }

    @Test
    void nullLlmInvokerFailsLlmChecks() {
        var validator = new CompositionValidator(
            registryWith("check-balance", "transfer"),
            new StubTemplateRegistry(), 0.7, null);

        var eval = new CompoundEvaluation(0.9, 0.8, "check-and-transfer", List.of());
        var result = validator.validate(candidate("check-balance", "transfer"), eval, List.of());

        assertThat(result.valid()).isFalse();
        assertThat(result.failures()).anyMatch(f -> f.contains("LLM unavailable"));
    }

    @Test
    void malformedLlmResponseProducesFailure() {
        io.casehub.platform.api.nlp.LlmInvoker brokenLlm = (sys, usr, timeout) -> "not json at all";
        var validator = new CompositionValidator(
            registryWith("a", "b"),
            new StubTemplateRegistry(), 0.0, brokenLlm);

        var eval = new CompoundEvaluation(0.5, 0.5, "ab", List.of());
        var result = validator.validate(candidate("a", "b"), eval, List.of());

        assertThat(result.valid()).isFalse();
        assertThat(result.failures()).anyMatch(f -> f.contains("failed to parse"));
    }

    @Test
    void allChecksPassWithCompatibleLlmResponses() {
        var validator = new CompositionValidator(
            registryWithParams(Map.of(
                "check-balance", Set.of("accountId"),
                "transfer", Set.of("toAccountId", "amount"))),
            new StubTemplateRegistry(), 0.7, SAFE_LLM);

        var eval = new CompoundEvaluation(0.9, 0.8, "check-and-transfer", List.of());
        var result = validator.validate(candidate("check-balance", "transfer"), eval, List.of());

        assertThat(result.valid()).isTrue();
        assertThat(result.failures()).isEmpty();
    }
}
