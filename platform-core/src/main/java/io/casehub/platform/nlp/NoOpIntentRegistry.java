package io.casehub.platform.nlp;

import io.casehub.platform.api.nlp.AtomicIntent;
import io.casehub.platform.api.nlp.IntentRegistry;

import java.util.Optional;
import java.util.Set;

public class NoOpIntentRegistry implements IntentRegistry {

    @Override
    public void register(AtomicIntent intent) {}

    @Override
    public Optional<AtomicIntent> resolve(String name, String namespace) {
        return Optional.empty();
    }

    @Override
    public Set<AtomicIntent> allIntents(String namespace) {
        return Set.of();
    }
}
