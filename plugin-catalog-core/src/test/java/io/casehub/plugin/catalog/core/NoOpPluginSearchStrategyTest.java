package io.casehub.plugin.catalog.core;

import io.casehub.plugin.manifest.PluginManifest;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class NoOpPluginSearchStrategyTest {

    private final NoOpPluginSearchStrategy strategy = new NoOpPluginSearchStrategy();

    @Test
    void returns_empty_for_any_query() {
        PluginManifest manifest = TestManifests.simple("p1", "1", "a plugin");
        assertThat(strategy.search("anything", List.of(manifest))).isEmpty();
    }

    @Test
    void returns_empty_for_empty_candidates() {
        assertThat(strategy.search("query", List.of())).isEmpty();
    }
}
