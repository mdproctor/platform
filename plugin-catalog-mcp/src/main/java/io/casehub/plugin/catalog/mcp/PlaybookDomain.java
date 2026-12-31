package io.casehub.plugin.catalog.mcp;

import io.casehub.platform.api.mcp.McpDomain;
import io.casehub.plugin.manifest.*;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import java.util.ArrayList;
import java.util.List;

@McpDomain("playbook")
@ApplicationScoped
public class PlaybookDomain {

    private final PluginCatalog catalog;
    private final PlaybookStore store;

    @Inject
    public PlaybookDomain(PluginCatalog catalog, PlaybookStore store) {
        this.catalog = catalog;
        this.store = store;
    }

    public PluginIdentity create(String name, String version,
                                  String description,
                                  List<String> intentPatterns,
                                  List<String> tags,
                                  String capabilitiesJson,
                                  String script) {
        if (name == null || name.isBlank())
            throw new IllegalArgumentException("Playbook name is required");
        if (description == null || description.isBlank())
            throw new IllegalArgumentException("Playbook description is required");
        if (script == null || script.isBlank())
            throw new IllegalArgumentException("Playbook script is required");

        String ver = (version == null || version.isBlank()) ? "1" : version;
        var identity = new PluginIdentity(name, ver, null);

        var provides = new ArrayList<Capability>();
        provides.add(new Capability("playbook", name, ver));
        var requires = List.<Capability>of();

        var capabilities = new PluginCapabilities(provides, requires);
        var discoverability = new PluginDiscoverability(
                description,
                intentPatterns != null ? intentPatterns : List.of(),
                tags != null ? tags : List.of(),
                null, null);
        var content = new PluginContent(ContentMode.STORED, "mvel", null);
        var lifecycle = new PluginLifecycle(LifecycleStatus.ACTIVE, null);
        var manifest = new PluginManifest(identity, capabilities, discoverability, content, lifecycle);

        store.store(identity, script);
        catalog.register(manifest);

        return identity;
    }

    public List<PluginIdentity> list() {
        return store.list();
    }

    public void delete(String name, String version) {
        var identity = new PluginIdentity(name, version, null);
        store.remove(identity);
        catalog.remove(identity);
    }

    public List<PluginManifest> search(String query) {
        return catalog.search(query);
    }
}
