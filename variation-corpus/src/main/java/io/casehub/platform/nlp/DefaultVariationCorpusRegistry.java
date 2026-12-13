package io.casehub.platform.nlp;

import io.casehub.platform.api.nlp.ManagedVariationCorpus;
import io.casehub.platform.api.nlp.VariationCorpusRegistry;
import jakarta.enterprise.context.ApplicationScoped;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

@ApplicationScoped
public class DefaultVariationCorpusRegistry implements VariationCorpusRegistry {

    private final ConcurrentHashMap<String, ManagedVariationCorpus> corpora = new ConcurrentHashMap<>();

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

    @Override
    public ManagedVariationCorpus resolveOrCreate(String name,
            Supplier<ManagedVariationCorpus> factory) {
        return corpora.computeIfAbsent(name, k -> factory.get());
    }
}
