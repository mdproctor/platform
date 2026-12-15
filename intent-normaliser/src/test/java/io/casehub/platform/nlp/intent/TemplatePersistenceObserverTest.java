package io.casehub.platform.nlp.intent;

import io.casehub.platform.api.nlp.ManagedVariationCorpus;
import io.casehub.platform.api.nlp.VariationCorpusRegistry;
import io.casehub.platform.nlp.InMemoryManagedVariationCorpus;
import io.casehub.template.registry.TemplateStore;
import io.casehub.template.registry.VariationTemplateRegisteredEvent;
import jakarta.enterprise.inject.Instance;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;

class TemplatePersistenceObserverTest {

    private RecordingTemplateStore store;
    private InMemoryManagedVariationCorpus corpus;
    private SimpleCorpusRegistry registry;
    private TemplatePersistenceObserver observer;

    @BeforeEach
    void setUp() {
        store = new RecordingTemplateStore();
        corpus = new InMemoryManagedVariationCorpus();
        registry = new SimpleCorpusRegistry();
        registry.register("travel", corpus);
        observer = new TemplatePersistenceObserver(new SingletonInstance<>(store), registry);
    }

    @Test
    void onTemplateRegistered_persistsToStore() {
        var event = new VariationTemplateRegisteredEvent(
                "travel", "book-flight", "please {action} a {dest}",
                Map.of("action", "VERB", "dest", "LOCATION"));

        observer.onTemplateRegistered(event);

        assertThat(store.saved).hasSize(1);
        assertThat(store.saved.get(0).canonical()).isEqualTo("book-flight");
        assertThat(store.saved.get(0).templatePattern()).isEqualTo("please {action} a {dest}");
        assertThat(store.saved.get(0).fieldTypes()).containsEntry("action", "VERB");
    }

    @Test
    void loadPersistedTemplates_loadsIntoCorpus() {
        store.templates.add(new TemplateStore.LearnedTemplate(
                "travel", "book-flight", "please {action} a {dest}",
                Map.of("action", "VERB", "dest", "LOCATION"), Instant.now()));

        observer.loadPersistedTemplates("travel");

        assertThat(corpus.allTemplates("book-flight")).contains("please {action} a {dest}");
    }

    @Test
    void loadPersistedTemplates_skipsWhenNoStore() {
        var noStoreObserver = new TemplatePersistenceObserver(new EmptyInstance<>(), registry);
        noStoreObserver.loadPersistedTemplates("travel");
        assertThat(corpus.allTemplates("book-flight")).isEmpty();
    }

    @Test
    void onStartup_loadsAllDiscoveredNamespaces() {
        var corpus2 = new InMemoryManagedVariationCorpus();
        registry.register("banking", corpus2);

        store.templates.add(new TemplateStore.LearnedTemplate(
                "travel", "book-flight", "please {action} a {dest}",
                java.util.Map.of("action", "VERB", "dest", "LOCATION"), java.time.Instant.now()));
        store.templates.add(new TemplateStore.LearnedTemplate(
                "banking", "check-balance", "show my {account} balance",
                java.util.Map.of("account", "NOUN"), java.time.Instant.now()));

        observer.onStartup(null);

        assertThat(corpus.allTemplates("book-flight")).contains("please {action} a {dest}");
        assertThat(corpus2.allTemplates("check-balance")).contains("show my {account} balance");
    }


    static class RecordingTemplateStore implements TemplateStore {
        final List<LearnedTemplate> saved = new ArrayList<>();
        final List<LearnedTemplate> templates = new ArrayList<>();

        @Override
        public void save(String namespace, String canonical, String templatePattern,
                         Map<String, String> fieldTypes) {
            saved.add(new LearnedTemplate(namespace, canonical, templatePattern, fieldTypes, Instant.now()));
        }

        @Override
        public List<LearnedTemplate> loadAll(String namespace) {
            return templates.stream().filter(t -> t.namespace().equals(namespace)).toList();
        }

        @Override
        public void delete(String namespace, String canonical, String templatePattern) {}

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

    @SuppressWarnings("unchecked")
    static class SingletonInstance<T> implements Instance<T> {
        private final T value;
        SingletonInstance(T value) { this.value = value; }
        @Override public T get() { return value; }
        @Override public boolean isUnsatisfied() { return false; }
        @Override public boolean isResolvable() { return true; }
        @Override public boolean isAmbiguous() { return false; }
        @Override public Instance<T> select(java.lang.annotation.Annotation... qualifiers) { return this; }
        @Override public <U extends T> Instance<U> select(Class<U> subtype, java.lang.annotation.Annotation... qualifiers) { throw new UnsupportedOperationException(); }
        @Override public <U extends T> Instance<U> select(jakarta.enterprise.util.TypeLiteral<U> subtype, java.lang.annotation.Annotation... qualifiers) { throw new UnsupportedOperationException(); }
        @Override public void destroy(T instance) {}
        @Override public Handle<T> getHandle() { throw new UnsupportedOperationException(); }
        @Override public Iterable<Handle<T>> handles() { throw new UnsupportedOperationException(); }
        @Override public java.util.Iterator<T> iterator() { return java.util.List.of(value).iterator(); }
    }

    @SuppressWarnings("unchecked")
    static class EmptyInstance<T> implements Instance<T> {
        @Override public T get() { throw new UnsupportedOperationException(); }
        @Override public boolean isUnsatisfied() { return true; }
        @Override public boolean isResolvable() { return false; }
        @Override public boolean isAmbiguous() { return false; }
        @Override public Instance<T> select(java.lang.annotation.Annotation... qualifiers) { return this; }
        @Override public <U extends T> Instance<U> select(Class<U> subtype, java.lang.annotation.Annotation... qualifiers) { throw new UnsupportedOperationException(); }
        @Override public <U extends T> Instance<U> select(jakarta.enterprise.util.TypeLiteral<U> subtype, java.lang.annotation.Annotation... qualifiers) { throw new UnsupportedOperationException(); }
        @Override public void destroy(T instance) {}
        @Override public Handle<T> getHandle() { throw new UnsupportedOperationException(); }
        @Override public Iterable<Handle<T>> handles() { throw new UnsupportedOperationException(); }
        @Override public java.util.Iterator<T> iterator() { return java.util.Collections.emptyIterator(); }
    }
}
