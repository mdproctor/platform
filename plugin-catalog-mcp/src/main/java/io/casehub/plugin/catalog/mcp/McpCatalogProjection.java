package io.casehub.plugin.catalog.mcp;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import io.casehub.platform.mcp.DomainModel;
import io.casehub.platform.mcp.DomainModelRegistry;
import io.casehub.platform.mcp.OperationDescriptor;
import io.casehub.plugin.manifest.*;
import io.quarkiverse.mcp.server.ToolManager;
import io.quarkiverse.mcp.server.ToolResponse;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;

@ApplicationScoped
public class McpCatalogProjection {

    private static final Logger LOG = Logger.getLogger(McpCatalogProjection.class);
    private final ObjectMapper mapper;

    private final PluginCatalog catalog;
    private final DomainModelRegistry domainModelRegistry;
    private final ToolManager toolManager;
    private final List<PluginExecutor> executors;
    private final List<String> projectedNamespaces;
    private final Map<String, PluginManifest> projectedManifests = new ConcurrentHashMap<>();
    private final Set<String> registeredNamespaces = ConcurrentHashMap.newKeySet();

    @Inject
    public McpCatalogProjection(PluginCatalog catalog,
                                 DomainModelRegistry domainModelRegistry,
                                 ToolManager toolManager,
                                 Instance<PluginExecutor> executors,
                                 @ConfigProperty(name = "casehub.mcp.catalog.projected-namespaces",
                                     defaultValue = "step.primitive,playbook")
                                 List<String> projectedNamespaces) {
        this(catalog, domainModelRegistry, toolManager,
             StreamSupport.stream(executors.spliterator(), false).toList(),
             projectedNamespaces);
    }

    McpCatalogProjection(PluginCatalog catalog,
                          DomainModelRegistry domainModelRegistry,
                          ToolManager toolManager,
                          List<PluginExecutor> executors,
                          List<String> projectedNamespaces) {
        this.catalog = catalog;
        this.domainModelRegistry = domainModelRegistry;
        this.toolManager = toolManager;
        this.executors = executors;
        this.projectedNamespaces = projectedNamespaces;
        this.mapper = new ObjectMapper();
        this.mapper.registerModule(new JavaTimeModule());
    }

    void onCatalogStartupComplete(@Observes CatalogStartupComplete event) {
        var manifests = catalog.all().stream()
            .filter(m -> CatalogToolNameUtils.isProjected(m, projectedNamespaces))
            .toList();

        for (var manifest : manifests) {
            projectManifest(manifest);
        }

        rebuildDomainModels();

        LOG.infof("Projected %d catalog entries as MCP tools (%d total in catalog)",
            manifests.size(), event.pluginCount());
    }

    void onPluginRegistered(@Observes PluginRegisteredEvent event) {
        if (event.phase() != RegistrationPhase.LATE) return;
        if (!CatalogToolNameUtils.isProjected(event.manifest(), projectedNamespaces)) return;
        projectManifest(event.manifest());
        rebuildDomainModels();
        LOG.infof("Late-registered catalog tool: %s",
            CatalogToolNameUtils.toolName(event.manifest().identity()));
    }

    void onPluginDeregistered(@Observes PluginDeregisteredEvent event) {
        String toolName = CatalogToolNameUtils.toolName(event.identity());
        if (projectedManifests.remove(toolName) != null) {
            if (toolManager != null) {
                toolManager.removeTool(toolName);
            }
            rebuildDomainModels();
            LOG.infof("Deregistered catalog tool: %s", toolName);
        }
    }

    Set<String> projectedToolNames() {
        return Set.copyOf(projectedManifests.keySet());
    }

    private void projectManifest(PluginManifest manifest) {
        String toolName = CatalogToolNameUtils.toolName(manifest.identity());
        String description = resolveDescription(manifest);

        if (toolManager != null) {
            registerWithToolManager(toolName, description, manifest);
        }

        projectedManifests.put(toolName, manifest);
    }

    private void registerWithToolManager(String toolName, String description, PluginManifest manifest) {
        var def = toolManager.newTool(toolName).setDescription(description);

        if (manifest.discoverability() != null
            && manifest.discoverability().inputSchema() != null
            && !manifest.discoverability().inputSchema().isEmpty()) {
            def.setInputSchema(manifest.discoverability().inputSchema());
        }

        def.setAnnotations(new ToolManager.ToolAnnotations(null, false, false, false, false));

        def.setHandler(args -> {
            try {
                PluginExecutor executor = executors.stream()
                    .filter(e -> e.supports(manifest))
                    .findFirst()
                    .orElseThrow(() -> new UnsupportedOperationException(
                        "No executor available for format: " + manifest.content().format()));
                Object result = executor.execute(manifest, args.args());
                return ToolResponse.success(mapper.writeValueAsString(result));
            } catch (UnsupportedOperationException e) {
                return ToolResponse.error(e.getMessage());
            } catch (Exception e) {
                LOG.errorf(e, "%s execution failed", toolName);
                return ToolResponse.error(e.getMessage());
            }
        }, true);

        def.register();
    }

    private String resolveDescription(PluginManifest manifest) {
        if (manifest.discoverability() != null && manifest.discoverability().description() != null) {
            return manifest.discoverability().description();
        }
        return "[" + primaryNamespace(manifest) + "] " + manifest.identity().name();
    }

    private void rebuildDomainModels() {
        for (String ns : registeredNamespaces) {
            domainModelRegistry.getDomain(ns).ifPresent(d -> {
                // Remove stale domains by re-registering with empty ops or skipping
            });
        }

        Map<String, List<PluginManifest>> byNamespace = projectedManifests.values().stream()
            .collect(Collectors.groupingBy(this::primaryNamespace));

        Set<String> activeNamespaces = new HashSet<>(byNamespace.keySet());

        for (String staleNs : registeredNamespaces) {
            if (!activeNamespaces.contains(staleNs)) {
                domainModelRegistry.deregister(staleNs);
            }
        }

        for (var entry : byNamespace.entrySet()) {
            String namespace = entry.getKey();
            List<OperationDescriptor> ops = entry.getValue().stream()
                .map(m -> new OperationDescriptor(
                    m.identity().name(),
                    OperationDescriptor.OperationType.MUTATION,
                    resolveDescription(m),
                    List.of(),
                    "Object",
                    null,
                    null))
                .toList();

            domainModelRegistry.register(new DomainModel(
                namespace, appFromNamespace(namespace),
                "Catalog-projected " + namespace + " tools",
                ops, List.of(), Map.of()));
        }

        registeredNamespaces.clear();
        registeredNamespaces.addAll(activeNamespaces);
    }

    private String primaryNamespace(PluginManifest manifest) {
        return manifest.capabilities().provides().stream()
            .filter(cap -> projectedNamespaces.contains(cap.namespace()))
            .map(Capability::namespace)
            .findFirst()
            .orElse("unknown");
    }

    private static String appFromNamespace(String namespace) {
        return namespace.contains(".") ? namespace.substring(0, namespace.indexOf('.')) : namespace;
    }
}
