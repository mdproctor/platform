package io.casehub.plugin.manifest;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface PluginCatalog {
    void register(PluginManifest manifest);
    void registerAll(Collection<PluginManifest> manifests);
    Optional<PluginManifest> resolve(String name, String version);
    List<PluginManifest> providing(String namespace, String name);
    List<PluginManifest> all();
    List<PluginManifest> dependencyOrder();
    List<Conflict> conflicts();

    default List<PluginManifest> search(String query) {return List.of();}

    void remove(PluginIdentity identity);

}
