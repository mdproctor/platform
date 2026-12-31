package io.casehub.plugin.catalog.core;

import io.casehub.plugin.manifest.PlaybookStore;
import io.casehub.plugin.manifest.PluginIdentity;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Alternative;
import jakarta.annotation.Priority;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

@ApplicationScoped
@Alternative
@Priority(1)
public class InMemoryPlaybookStore implements PlaybookStore {

    private final ConcurrentHashMap<String, Entry> entries = new ConcurrentHashMap<>();

    @Override
    public void store(PluginIdentity identity, String content) {
        entries.put(key(identity), new Entry(identity, content));
    }

    @Override
    public Optional<String> load(PluginIdentity identity) {
        Entry e = entries.get(key(identity));
        return e != null ? Optional.of(e.content) : Optional.empty();
    }

    @Override
    public void remove(PluginIdentity identity) {
        entries.remove(key(identity));
    }

    @Override
    public List<PluginIdentity> list() {
        return entries.values().stream().map(e -> e.identity).toList();
    }

    private static String key(PluginIdentity id) {
        return id.name() + ":" + id.version();
    }

    private record Entry(PluginIdentity identity, String content) {}
}
