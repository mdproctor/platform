package io.casehub.plugin.catalog.jpa;

import io.casehub.plugin.manifest.PlaybookStore;
import io.casehub.plugin.manifest.PluginIdentity;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

@QuarkusTest
class JpaPlaybookStoreTest {

    @Inject
    JpaPlaybookStore store;

    @BeforeEach
    @Transactional
    void cleanUp() {
        store.list().forEach(id -> store.remove(id));
    }

    private PluginIdentity id(String name, String version) {
        return new PluginIdentity(name, version, null);
    }

    @Test
    void store_then_load() {
        store.store(id("p1", "1"), "script-content");
        assertThat(store.load(id("p1", "1"))).contains("script-content");
    }

    @Test
    void store_upsert() {
        store.store(id("p1", "1"), "v1");
        store.store(id("p1", "1"), "v2");
        assertThat(store.load(id("p1", "1"))).contains("v2");
    }

    @Test
    void load_absent() {
        assertThat(store.load(id("unknown", "1"))).isEmpty();
    }

    @Test
    void remove_then_load() {
        store.store(id("p1", "1"), "content");
        store.remove(id("p1", "1"));
        assertThat(store.load(id("p1", "1"))).isEmpty();
    }

    @Test
    void remove_absent_no_exception() {
        assertThatCode(() -> store.remove(id("unknown", "1"))).doesNotThrowAnyException();
    }

    @Test
    void list_empty() {
        assertThat(store.list()).isEmpty();
    }

    @Test
    void list_after_stores() {
        store.store(id("a", "1"), "s1");
        store.store(id("b", "1"), "s2");
        assertThat(store.list()).hasSize(2);
    }

    @Test
    void upsert_single_row() {
        store.store(id("p1", "1"), "v1");
        store.store(id("p1", "1"), "v2");
        assertThat(store.load(id("p1", "1"))).contains("v2");
        assertThat(store.list()).hasSize(1);
    }

    @Test
    void key_isolation() {
        store.store(id("a", "1"), "c1");
        store.store(id("a", "2"), "c2");
        assertThat(store.load(id("a", "1"))).contains("c1");
        assertThat(store.load(id("a", "2"))).contains("c2");
    }
}
