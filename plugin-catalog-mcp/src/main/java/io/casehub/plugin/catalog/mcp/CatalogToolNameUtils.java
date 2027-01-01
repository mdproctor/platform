package io.casehub.plugin.catalog.mcp;

import io.casehub.plugin.manifest.PluginIdentity;
import io.casehub.plugin.manifest.PluginManifest;

import java.util.List;
import java.util.Locale;

final class CatalogToolNameUtils {

    private static final String PREFIX = "step_";

    private CatalogToolNameUtils() {}

    static String toolName(PluginIdentity identity) {
        String sanitised = identity.name()
            .toLowerCase(Locale.ROOT)
            .replace('-', '_')
            .replaceAll("[^a-z0-9_]", "");
        return PREFIX + sanitised;
    }

    static boolean isProjected(PluginManifest manifest, List<String> projectedNamespaces) {
        if (manifest.capabilities() == null) return false;
        return manifest.capabilities().provides().stream()
            .anyMatch(cap -> projectedNamespaces.contains(cap.namespace()));
    }
}
