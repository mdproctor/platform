package io.casehub.plugin.manifest;

import java.util.List;

@FunctionalInterface
public interface PluginSearchStrategy {
    List<PluginManifest> search(String query, List<PluginManifest> candidates);
}
