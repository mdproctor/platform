package io.casehub.platform.nlp.intent;

import io.casehub.platform.api.nlp.ManagedVariationCorpus;
import io.casehub.platform.api.nlp.VariationCorpusRegistry;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

class StubVariationCorpusRegistry implements VariationCorpusRegistry {

    private final Map<String, ManagedVariationCorpus> corpora = new HashMap<>();

    @Override
    public void register(String name, ManagedVariationCorpus corpus) {
        corpora.put(name, corpus);
    }

    @Override
    public Optional<ManagedVariationCorpus> resolve(String name) {
        return Optional.ofNullable(corpora.get(name));
    }

    @Override
    public Map<String, ManagedVariationCorpus> discover() {
        return Map.copyOf(corpora);
    }

    @Override
    public boolean deregister(String name) {
        return corpora.remove(name) != null;
    }
}
