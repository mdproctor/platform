package io.casehub.plugin.catalog.core;

import io.casehub.plugin.manifest.PluginManifest;
import io.casehub.plugin.manifest.PluginSearchStrategy;
import io.quarkus.arc.DefaultBean;
import jakarta.enterprise.context.ApplicationScoped;

import java.util.List;

@ApplicationScoped
@DefaultBean
public class NoOpPluginSearchStrategy implements PluginSearchStrategy {
    @Override
    public List<PluginManifest> search(String query, List<PluginManifest> candidates) {
        return List.of();
    }
}
