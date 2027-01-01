package io.casehub.plugin.catalog.mcp;

import io.casehub.plugin.manifest.*;

import java.util.*;

class StubPluginCatalog implements PluginCatalog {

    private final List<PluginManifest> manifests = new ArrayList<>();

    void add(PluginManifest manifest) {
        manifests.add(manifest);
    }

    @Override
    public void register(PluginManifest manifest) {
        manifests.add(manifest);
    }

    @Override
    public void registerAll(Collection<PluginManifest> m) {
        manifests.addAll(m);
    }

    @Override
    public Optional<PluginManifest> resolve(String name, String version) {
        return manifests.stream()
            .filter(m -> m.identity().name().equals(name) && m.identity().version().equals(version))
            .findFirst();
    }

    @Override
    public List<PluginManifest> providing(String namespace, String name) {
        return manifests.stream()
            .filter(m -> m.capabilities().provides().stream()
                .anyMatch(c -> c.namespace().equals(namespace) && c.name().equals(name)))
            .toList();
    }

    @Override
    public List<PluginManifest> all() {
        return List.copyOf(manifests);
    }

    @Override
    public List<PluginManifest> dependencyOrder() {
        return all();
    }

    @Override
    public List<Conflict> conflicts() {
        return List.of();
    }

    @Override
    public void remove(PluginIdentity identity) {
        manifests.removeIf(m -> m.identity().name().equals(identity.name())
            && m.identity().version().equals(identity.version()));
    }
}
