package io.casehub.plugin.catalog.core;

import io.casehub.plugin.manifest.PlaybookStore;
import io.casehub.plugin.manifest.PluginIdentity;
import io.quarkus.arc.DefaultBean;
import jakarta.enterprise.context.ApplicationScoped;

import java.util.List;
import java.util.Optional;

@ApplicationScoped
@DefaultBean
public class NoOpPlaybookStore implements PlaybookStore {
    @Override public void store(PluginIdentity identity, String content) {}
    @Override public Optional<String> load(PluginIdentity identity) { return Optional.empty(); }
    @Override public void remove(PluginIdentity identity) {}
    @Override public List<PluginIdentity> list() { return List.of(); }
}
