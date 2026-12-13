package io.casehub.platform.nlp;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class DefaultVariationCorpusRegistryTest {

    private DefaultVariationCorpusRegistry registry;

    @BeforeEach
    void setUp() {
        registry = new DefaultVariationCorpusRegistry();
    }

    @Test
    void registerAndResolve() {
        var corpus = new InMemoryManagedVariationCorpus();
        registry.register("test", corpus);
        assertThat(registry.resolve("test")).contains(corpus);
    }

    @Test
    void resolveUnknownReturnsEmpty() {
        assertThat(registry.resolve("unknown")).isEmpty();
    }

    @Test
    void discover() {
        var c1 = new InMemoryManagedVariationCorpus();
        var c2 = new InMemoryManagedVariationCorpus();
        registry.register("a", c1);
        registry.register("b", c2);
        var all = registry.discover();
        assertThat(all).hasSize(2);
        assertThat(all).containsKeys("a", "b");
    }

    @Test
    void deregister() {
        registry.register("test", new InMemoryManagedVariationCorpus());
        assertThat(registry.deregister("test")).isTrue();
        assertThat(registry.resolve("test")).isEmpty();
    }

    @Test
    void deregisterUnknownReturnsFalse() {
        assertThat(registry.deregister("unknown")).isFalse();
    }

    @Test
    void resolveOrCreate_createsOnFirstCall() {
        var corpus = registry.resolveOrCreate("test:transferred", InMemoryManagedVariationCorpus::new);
        assertThat(corpus).isNotNull();
        assertThat(registry.resolve("test:transferred")).isPresent();
    }

    @Test
    void resolveOrCreate_returnsSameOnSecondCall() {
        var first = registry.resolveOrCreate("test:transferred", InMemoryManagedVariationCorpus::new);
        var second = registry.resolveOrCreate("test:transferred", InMemoryManagedVariationCorpus::new);
        assertThat(first).isSameAs(second);
    }
}
