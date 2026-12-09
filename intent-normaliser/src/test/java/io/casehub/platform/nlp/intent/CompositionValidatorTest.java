package io.casehub.platform.nlp.intent;

import io.casehub.platform.api.nlp.AtomicIntent;
import io.casehub.platform.api.nlp.CompositionMode;
import io.casehub.platform.api.nlp.IntentRegistry;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.*;
import static org.assertj.core.api.Assertions.*;

class CompositionValidatorTest {

    private static IntentRegistry registryWith(String... intents) {
        Set<String> known = Set.of(intents);
        return new IntentRegistry() {
            @Override
            public void register(AtomicIntent intent) {}
            @Override
            public Optional<AtomicIntent> resolve(String name, String namespace) {
                return known.contains(name)
                    ? Optional.of(new AtomicIntent(name, namespace, Set.of()))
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
            CandidateState.PROMOTABLE, 0, Instant.now(), Instant.now());
    }

    @Test
    void unknownComponentFailsNamespaceAndAuthorityChecks() {
        var validator = new CompositionValidator(
            registryWith("check-balance"),
            new StubTemplateRegistry(), 0.7);

        var eval = new CompoundEvaluation(0.9, 0.8, "test", List.of());
        var result = validator.validate(candidate("check-balance", "unknown-intent"), eval, List.of());

        assertThat(result.valid()).isFalse();
        assertThat(result.failures()).anyMatch(f -> f.contains("not registered"));
    }

    @Test
    void lowCoherenceFailsValidation() {
        var validator = new CompositionValidator(
            registryWith("check-balance", "transfer"),
            new StubTemplateRegistry(), 0.7);

        var eval = new CompoundEvaluation(0.3, 0.8, "test", List.of());
        var result = validator.validate(candidate("check-balance", "transfer"), eval, List.of());

        assertThat(result.valid()).isFalse();
        assertThat(result.failures()).anyMatch(f -> f.contains("coherence"));
    }

    @Test
    void validCandidatePassesAllChecks() {
        var validator = new CompositionValidator(
            registryWith("check-balance", "transfer"),
            new StubTemplateRegistry(), 0.7);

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
            new StubTemplateRegistry(), 0.0);

        var eval = new CompoundEvaluation(0.5, 0.5, "abc", List.of());
        var result = validator.validate(candidate("a", "b", "c"), eval, List.of());

        assertThat(result.valid()).isTrue();
    }
}
