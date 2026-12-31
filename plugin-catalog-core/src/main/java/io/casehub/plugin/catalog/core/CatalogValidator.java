package io.casehub.plugin.catalog.core;

import io.casehub.plugin.manifest.CapabilityValidator;
import io.casehub.plugin.manifest.PluginCatalog;
import io.casehub.plugin.manifest.PluginManifest;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import java.util.List;
import java.util.stream.Collectors;

@ApplicationScoped
public class CatalogValidator {

    private final PluginCatalog catalog;

    @Inject
    public CatalogValidator(PluginCatalog catalog) {
        this.catalog = catalog;
    }

    public void validateAll(String runtimeVersion) {
        var manifests = catalog.all();
        var available = manifests.stream()
            .flatMap(m -> m.capabilities().provides().stream())
            .map(c -> c.namespace() + ":" + c.name())
            .collect(Collectors.toSet());

        var violations = CapabilityValidator.validate(manifests, runtimeVersion, available);
        if (!violations.isEmpty()) {
            throw new IllegalStateException(CapabilityValidator.formatViolations(violations));
        }

        var conflicts = catalog.conflicts();
        if (!conflicts.isEmpty()) {
            var sb = new StringBuilder("Plugin capability conflicts:\n");
            for (var c : conflicts) {
                sb.append("  %s and %s both provide %s:%s\n".formatted(
                    c.provider1().name(), c.provider2().name(),
                    c.contested().namespace(), c.contested().name()));
            }
            throw new IllegalStateException(sb.toString().stripTrailing());
        }
    }

    public List<String> validateSingle(PluginManifest manifest) {
        var warnings = new java.util.ArrayList<String>();
        var available = catalog.all().stream()
                               .flatMap(m -> m.capabilities().provides().stream())
                               .map(c -> c.namespace() + ":" + c.name())
                               .collect(java.util.stream.Collectors.toSet());
        for (var req : manifest.capabilities().requires()) {
            String key = req.namespace() + ":" + req.name();
            if (!available.contains(key)) {
                warnings.add("Unsatisfied capability: " + key + " required by " + manifest.identity().name());
            }
        }
        for (var prov : manifest.capabilities().provides()) {
            String key = prov.namespace() + ":" + prov.name();
            boolean duplicate = catalog.all().stream()
                                       .filter(m -> !m.identity().equals(manifest.identity()))
                                       .flatMap(m -> m.capabilities().provides().stream())
                                       .anyMatch(c -> (c.namespace() + ":" + c.name()).equals(key));
            if (duplicate) {
                warnings.add("Duplicate provider: " + key + " already provided, now also by " + manifest.identity().name());
            }
        }
        return warnings;
    }

}
