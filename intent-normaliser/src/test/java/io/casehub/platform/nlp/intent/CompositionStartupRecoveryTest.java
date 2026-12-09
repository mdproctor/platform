package io.casehub.platform.nlp.intent;

import io.casehub.platform.api.nlp.AtomicIntent;
import io.casehub.platform.api.nlp.IntentRegistry;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.assertj.core.api.Assertions.*;

class CompositionStartupRecoveryTest {

    @Test
    void recoveryRegistersPromotedIntents() {
        var sourceRegistry = new PromotedIntentSourceRegistry();
        sourceRegistry.recordSource("check-and-transfer", "banking", "cand-1",
            Set.of("amount"), List.of("check then transfer", "check and transfer"));

        var registeredIntents = new ArrayList<AtomicIntent>();
        IntentRegistry intentRegistry = stubRegistry(registeredIntents);

        var recovery = new CompositionStartupRecovery(sourceRegistry, intentRegistry);
        int recovered = recovery.recover();

        assertThat(recovered).isEqualTo(1);
        assertThat(registeredIntents).hasSize(1);
        assertThat(registeredIntents.get(0).name()).isEqualTo("check-and-transfer");
        assertThat(registeredIntents.get(0).namespace()).isEqualTo("banking");
        assertThat(registeredIntents.get(0).parameters()).containsExactly("amount");
    }

    @Test
    void recoverySkipsAlreadyRegisteredIntents() {
        var sourceRegistry = new PromotedIntentSourceRegistry();
        sourceRegistry.recordSource("existing-intent", "banking", "cand-2",
            Set.of(), List.of("existing"));

        var registeredIntents = new ArrayList<AtomicIntent>();
        registeredIntents.add(new AtomicIntent("existing-intent", "banking", Set.of()));
        IntentRegistry intentRegistry = stubRegistry(registeredIntents);

        var recovery = new CompositionStartupRecovery(sourceRegistry, intentRegistry);
        int recovered = recovery.recover();

        assertThat(recovered).isEqualTo(0);
        assertThat(registeredIntents).hasSize(1);
    }

    @Test
    void recoveryHandlesEmptySourceRegistry() {
        var sourceRegistry = new PromotedIntentSourceRegistry();
        var registeredIntents = new ArrayList<AtomicIntent>();
        IntentRegistry intentRegistry = stubRegistry(registeredIntents);

        var recovery = new CompositionStartupRecovery(sourceRegistry, intentRegistry);
        int recovered = recovery.recover();

        assertThat(recovered).isEqualTo(0);
        assertThat(registeredIntents).isEmpty();
    }

    @Test
    void recoveryRegistersMultiplePromotedIntents() {
        var sourceRegistry = new PromotedIntentSourceRegistry();
        sourceRegistry.recordSource("intent-a", "ns", "c1", Set.of(), List.of("a"));
        sourceRegistry.recordSource("intent-b", "ns", "c2", Set.of("x"), List.of("b"));

        var registeredIntents = new ArrayList<AtomicIntent>();
        IntentRegistry intentRegistry = stubRegistry(registeredIntents);

        var recovery = new CompositionStartupRecovery(sourceRegistry, intentRegistry);
        int recovered = recovery.recover();

        assertThat(recovered).isEqualTo(2);
        assertThat(registeredIntents).hasSize(2);
    }

    private static IntentRegistry stubRegistry(List<AtomicIntent> store) {
        return new IntentRegistry() {
            @Override
            public void register(AtomicIntent intent) { store.add(intent); }
            @Override
            public Optional<AtomicIntent> resolve(String name, String namespace) {
                return store.stream()
                    .filter(i -> i.name().equals(name) && i.namespace().equals(namespace))
                    .findFirst();
            }
            @Override
            public Set<AtomicIntent> allIntents(String namespace) { return Set.of(); }
        };
    }
}
