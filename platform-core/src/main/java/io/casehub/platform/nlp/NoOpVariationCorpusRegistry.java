package io.casehub.platform.nlp;

import io.casehub.platform.api.nlp.ManagedVariationCorpus;
import io.casehub.platform.api.nlp.VariationCorpusRegistry;

import java.util.Map;
import java.util.Optional;

public class NoOpVariationCorpusRegistry implements VariationCorpusRegistry {

    @Override
    public void register(String name, ManagedVariationCorpus corpus) {}

    @Override
    public Optional<ManagedVariationCorpus> resolve(String name) {
        return Optional.empty();
    }

    @Override
    public Map<String, ManagedVariationCorpus> discover() {
        return Map.of();
    }

    @Override
    public boolean deregister(String name) {
        return false;
    }
}
