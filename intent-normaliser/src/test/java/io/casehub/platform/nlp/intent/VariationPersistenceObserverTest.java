package io.casehub.platform.nlp.intent;

import io.casehub.platform.api.nlp.ManagedVariationCorpus;
import io.casehub.platform.api.nlp.VariationCorpusRegistry;
import io.casehub.template.registry.VariationLiteralRegisteredEvent;
import io.casehub.template.registry.VariationStore;
import jakarta.enterprise.inject.Instance;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;

class VariationPersistenceObserverTest {

    private RecordingVariationStore store;
    private InMemoryVariationCorpus corpus;
    private SimpleCorpusRegistry registry;
    private VariationPersistenceObserver observer;

    @BeforeEach
    void setUp() {
        store = new RecordingVariationStore();
        corpus = new InMemoryVariationCorpus();
        registry = new SimpleCorpusRegistry();
        registry.register("travel", corpus);
        observer = new VariationPersistenceObserver(
                new TemplatePersistenceObserverTest.SingletonInstance<>(store), registry);
    }

    @Test
    void onVariationRegistered_persistsToStore() {
        var event = new VariationLiteralRegisteredEvent(
                "travel", "book-flight", "please book a flight to paris");

        observer.onVariationRegistered(event);

        assertThat(store.saved).hasSize(1);
        assertThat(store.saved.get(0).templateName()).isEqualTo("book-flight");
        assertThat(store.saved.get(0).pattern()).isEqualTo("please book a flight to paris");
        assertThat(store.saved.get(0).namespace()).isEqualTo("travel");
    }

    @Test
    void loadPersistedVariations_loadsIntoCorpus() {
        store.variations.add(new VariationStore.LearnedVariation(
                "travel", "book-flight", "please book a flight to paris", Instant.now()));

        observer.loadPersistedVariations("travel");

        assertThat(corpus.variationsOf("book-flight")).contains("please book a flight to paris");
    }

    @Test
    void loadPersistedVariations_skipsWhenNoStore() {
        var noStoreObserver = new VariationPersistenceObserver(
                new TemplatePersistenceObserverTest.EmptyInstance<>(), registry);
        noStoreObserver.loadPersistedVariations("travel");
        assertThat(corpus.variationsOf("book-flight")).isEmpty();
    }

    @Test
    void onStartup_loadsAllDiscoveredNamespaces() {
        var corpus2 = new InMemoryVariationCorpus();
        registry.register("banking", corpus2);

        store.variations.add(new VariationStore.LearnedVariation(
                "travel", "book-flight", "please book a flight to paris", Instant.now()));
        store.variations.add(new VariationStore.LearnedVariation(
                "banking", "check-balance", "show me my balance", Instant.now()));

        observer.onStartup(null);

        assertThat(corpus.variationsOf("book-flight")).contains("please book a flight to paris");
        assertThat(corpus2.variationsOf("check-balance")).contains("show me my balance");
    }

    @Test
    void onVariationRegistered_skipsWhenNoStore() {
        var noStoreObserver = new VariationPersistenceObserver(
                new TemplatePersistenceObserverTest.EmptyInstance<>(), registry);
        var event = new VariationLiteralRegisteredEvent(
                "travel", "book-flight", "please book a flight");

        noStoreObserver.onVariationRegistered(event);
        // no exception, no persistence
    }


    static class RecordingVariationStore implements VariationStore {
        final List<LearnedVariation> saved = new ArrayList<>();
        final List<LearnedVariation> variations = new ArrayList<>();

        @Override
        public void save(String namespace, String templateName, String pattern) {
            saved.add(new LearnedVariation(namespace, templateName, pattern, Instant.now()));
        }

        @Override
        public List<LearnedVariation> loadAll(String namespace) {
            return variations.stream().filter(v -> v.namespace().equals(namespace)).toList();
        }

        @Override
        public void delete(String namespace, String templateName, String pattern) {}

        @Override
        public void deleteAll(String namespace) {}
    }

    static class SimpleCorpusRegistry implements VariationCorpusRegistry {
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
    }
}
