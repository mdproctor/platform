package io.casehub.plugin.catalog.core;

import io.casehub.plugin.manifest.*;

import java.util.List;
import java.util.Map;

final class TestManifests {

    static PluginManifest simple(String name, String version, String description) {
        return new PluginManifest(
                new PluginIdentity(name, version, null),
                PluginCapabilities.NONE,
                new PluginDiscoverability(description, List.of(), List.of(), Map.of(), Map.of()),
                new PluginContent(ContentMode.REFERENCED, "java-plugin", null),
                new PluginLifecycle(LifecycleStatus.ACTIVE, null));
    }

    static PluginManifest stored(String name, String version, String description) {
        return new PluginManifest(
                new PluginIdentity(name, version, null),
                new PluginCapabilities(
                        List.of(new Capability("playbook", name, version)),
                        List.of()),
                new PluginDiscoverability(description, List.of(), List.of(), Map.of(), Map.of()),
                new PluginContent(ContentMode.STORED, "mvel", null),
                new PluginLifecycle(LifecycleStatus.ACTIVE, null));
    }

    private TestManifests() {}
}
