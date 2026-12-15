package io.casehub.platform.nlp.intent;

import io.casehub.platform.api.nlp.VariationCorpusRegistry;
import io.casehub.platform.nlp.InMemoryManagedVariationCorpus;
import io.casehub.template.registry.TemplateStore;
import io.casehub.template.registry.VariationTemplateRegisteredEvent;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class TemplatePersistenceObserverTest {

    @Test
    void onTemplateRegistered_persists_to_store() {
        var store = new RecordingTemplateStore();
        var registry = new StubCorpusRegistry();
        var observer = new TemplatePersistenceObserver(store, registry);

        observer.onTemplateRegistered(new VariationTemplateRegisteredEvent(
                "banking", "transfer", "transfer {amount} to {recipient}",
                Map.of("amount", "MONEY", "recipient", "NAME")));

        assertThat(store.saved).hasSize(1);
        assertThat(store.saved.get(0).namespace()).isEqualTo("banking");
        assertThat(store.saved.get(0).canonical()).isEqualTo("transfer");
        assertThat(store.saved.get(0).pattern()).isEqualTo("transfer {amount} to {recipient}");
    }

    @Test
    void loadPersistedTemplates_loads_into_corpus() {
        var corpus = new InMemoryManagedVariationCorpus();
        var registry = new StubCorpusRegistry();
        registry.register("banking", corpus);

        var store = new RecordingTemplateStore();
        store.preloaded.add(new TemplateStore.LearnedTemplate(
                "banking", "transfer", "transfer {amount} to {recipient}",
                Map.of("amount", "MONEY", "recipient", "NAME"), Instant.now()));

        var observer = new TemplatePersistenceObserver(store, registry);
        observer.loadPersistedTemplates("banking");

        assertThat(corpus.allTemplates("transfer")).containsExactly("transfer {amount} to {recipient}");
    }

    @Test
    void loadPersistedTemplates_skips_when_corpus_absent() {
        var store = new RecordingTemplateStore();
        store.preloaded.add(new TemplateStore.LearnedTemplate(
                "banking", "transfer", "transfer {amount} to {recipient}",
                Map.of("amount", "MONEY"), Instant.now()));

        var registry = new StubCorpusRegistry();
        var observer = new TemplatePersistenceObserver(store, registry);
        observer.loadPersistedTemplates("banking");
    }

    @Test
    void noOp_store_does_not_throw() {
        var registry = new StubCorpusRegistry();
        var observer = new TemplatePersistenceObserver(TemplateStore.noOp(), registry);
        observer.onTemplateRegistered(new VariationTemplateRegisteredEvent(
                "ns", "intent", "pattern {x}", Map.of("x", "TEXT")));
        observer.loadPersistedTemplates("ns");
    }

    static class RecordingTemplateStore implements TemplateStore {
        final List<LearnedTemplate> saved = new ArrayList<>();
        final List<LearnedTemplate> preloaded = new ArrayList<>();

        @Override
        public void save(String namespace, String canonical, String pattern, Map<String, String> fieldTypes) {
            saved.add(new LearnedTemplate(namespace, canonical, pattern, fieldTypes, Instant.now()));
        }

        @Override
        public List<LearnedTemplate> loadAll(String namespace) {
            return preloaded.stream().filter(t -> t.namespace().equals(namespace)).toList();
        }

        @Override
        public void delete(String namespace, String canonical, String pattern) {}

        @Override
        public void deleteAll(String namespace) {}
    }

    static class StubCorpusRegistry implements VariationCorpusRegistry {
        private final java.util.concurrent.ConcurrentHashMap<String, io.casehub.platform.api.nlp.ManagedVariationCorpus> corpora = new java.util.concurrent.ConcurrentHashMap<>();

        @Override
        public void register(String name, io.casehub.platform.api.nlp.ManagedVariationCorpus corpus) {
            corpora.put(name, corpus);
        }

        @Override
        public Optional<io.casehub.platform.api.nlp.ManagedVariationCorpus> resolve(String name) {
            return Optional.ofNullable(corpora.get(name));
        }

        @Override
        public Map<String, io.casehub.platform.api.nlp.ManagedVariationCorpus> discover() {
            return Map.copyOf(corpora);
        }

        @Override
        public boolean deregister(String name) {
            return corpora.remove(name) != null;
        }
    }
}
