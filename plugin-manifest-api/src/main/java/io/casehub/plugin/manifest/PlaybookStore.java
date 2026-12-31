package io.casehub.plugin.manifest;

import java.util.List;
import java.util.Optional;

public interface PlaybookStore {
    void store(PluginIdentity identity, String content);
    Optional<String> load(PluginIdentity identity);
    void remove(PluginIdentity identity);
    List<PluginIdentity> list();
}
