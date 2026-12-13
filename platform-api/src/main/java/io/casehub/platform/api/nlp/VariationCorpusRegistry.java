package io.casehub.platform.api.nlp;

import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

public interface VariationCorpusRegistry {

    void register(String name, ManagedVariationCorpus corpus);

    Optional<ManagedVariationCorpus> resolve(String name);

    Map<String, ManagedVariationCorpus> discover();

    boolean deregister(String name);

    default ManagedVariationCorpus resolveOrCreate(String name,
            Supplier<ManagedVariationCorpus> factory) {
        return resolve(name).orElseGet(() -> {
            ManagedVariationCorpus corpus = factory.get();
            register(name, corpus);
            return corpus;
        });
    }
}
