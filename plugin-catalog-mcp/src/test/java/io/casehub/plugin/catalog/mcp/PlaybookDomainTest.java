package io.casehub.plugin.catalog.mcp;

import io.casehub.plugin.catalog.core.DefaultPluginCatalog;
import io.casehub.plugin.catalog.core.InMemoryPlaybookStore;
import io.casehub.plugin.catalog.core.NoOpPluginCatalogStore;
import io.casehub.plugin.manifest.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.*;

class PlaybookDomainTest {

    private DefaultPluginCatalog catalog;
    private InMemoryPlaybookStore store;
    private PlaybookDomain domain;

    @BeforeEach
    void setUp() {
        store = new InMemoryPlaybookStore();
        PluginSearchStrategy strategy = (query, candidates) -> {
            if (query == null || query.isBlank()) return List.of();
            String lower = query.toLowerCase();
            return candidates.stream()
                    .filter(m -> m.discoverability() != null
                            && m.discoverability().description() != null
                            && m.discoverability().description().toLowerCase().contains(lower))
                    .toList();
        };
        catalog = new DefaultPluginCatalog(new NoOpPluginCatalogStore(), strategy);
        domain = new PlaybookDomain(catalog, store);
    }

    @Test
    void create_stores_content_and_registers() {
        var result = domain.create("incident-response", "1",
                "Automated incident response playbook", null, null, null,
                "rule { when { ... } then { ... } }");
        assertThat(result.name()).isEqualTo("incident-response");
        assertThat(store.load(new PluginIdentity("incident-response", "1", null)))
                .contains("rule { when { ... } then { ... } }");
        assertThat(catalog.resolve("incident-response", "1")).isPresent();
    }

    @Test
    void create_manifest_has_stored_mode_and_playbook_capability() {
        domain.create("ir", "1", "desc", null, null, null, "script");
        var manifest = catalog.resolve("ir", "1").orElseThrow();
        assertThat(manifest.content().mode()).isEqualTo(ContentMode.STORED);
        assertThat(manifest.content().format()).isEqualTo("mvel");
        assertThat(manifest.capabilities().provides())
                .extracting(Capability::namespace).contains("playbook");
    }

    @Test
    void create_default_version() {
        var result = domain.create("ir", null, "desc", null, null, null, "script");
        assertThat(result.version()).isEqualTo("1");
    }

    @Test
    void create_missing_name_throws() {
        assertThatThrownBy(() -> domain.create(null, "1", "desc", null, null, null, "script"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void create_missing_description_throws() {
        assertThatThrownBy(() -> domain.create("ir", "1", null, null, null, null, "script"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void create_missing_script_throws() {
        assertThatThrownBy(() -> domain.create("ir", "1", "desc", null, null, null, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void delete_removes_from_store_and_catalog() {
        domain.create("ir", "1", "desc", null, null, null, "script");
        domain.delete("ir", "1");
        assertThat(store.load(new PluginIdentity("ir", "1", null))).isEmpty();
        assertThat(catalog.resolve("ir", "1")).isEmpty();
    }

    @Test
    void delete_absent_no_exception() {
        assertThatCode(() -> domain.delete("x", "1")).doesNotThrowAnyException();
    }

    @Test
    void list_delegates_to_store() {
        domain.create("a", "1", "desc-a", null, null, null, "s1");
        domain.create("b", "1", "desc-b", null, null, null, "s2");
        assertThat(domain.list()).hasSize(2);
    }

    @Test
    void search_delegates_to_catalog() {
        domain.create("ir", "1", "incident response automation", null, null, null, "script");
        assertThat(domain.search("incident")).hasSize(1);
        assertThat(domain.search("unknown")).isEmpty();
    }

    @Test
    void create_then_search_discoverable() {
        domain.create("ir", "1", "automated incident response", null, null, null, "script");
        var results = domain.search("incident response");
        assertThat(results).hasSize(1);
        assertThat(results.get(0).identity().name()).isEqualTo("ir");
    }

    @Test
    void create_idempotent_upsert() {
        domain.create("ir", "1", "v1 description", null, null, null, "script-v1");
        domain.create("ir", "1", "v2 description", null, null, null, "script-v2");
        assertThat(store.load(new PluginIdentity("ir", "1", null))).contains("script-v2");
        assertThat(catalog.all()).hasSize(1);
    }
}
