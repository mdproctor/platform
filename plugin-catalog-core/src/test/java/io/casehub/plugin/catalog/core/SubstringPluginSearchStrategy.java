package io.casehub.plugin.catalog.core;

import io.casehub.plugin.manifest.PluginManifest;
import io.casehub.plugin.manifest.PluginSearchStrategy;

import java.util.List;

public class SubstringPluginSearchStrategy implements PluginSearchStrategy {

    @Override
    public List<PluginManifest> search(String query, List<PluginManifest> candidates) {
        if (query == null || query.isBlank()) return List.of();
        String lower = query.toLowerCase();
        return candidates.stream()
                .filter(m -> matches(m, lower))
                .toList();
    }

    private boolean matches(PluginManifest m, String lower) {
        if (m.discoverability() == null) return false;
        var d = m.discoverability();
        if (d.description() != null && d.description().toLowerCase().contains(lower)) return true;
        if (d.intentPatterns() != null
                && d.intentPatterns().stream().anyMatch(p -> p.toLowerCase().contains(lower))) return true;
        if (d.tags() != null
                && d.tags().stream().anyMatch(t -> t.toLowerCase().contains(lower))) return true;
        return false;
    }
}
