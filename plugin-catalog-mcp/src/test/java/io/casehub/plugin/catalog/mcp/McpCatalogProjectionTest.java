package io.casehub.plugin.catalog.mcp;

import io.casehub.plugin.manifest.*;
import io.casehub.plugin.catalog.core.NoOpPluginExecutor;
import io.casehub.platform.mcp.DomainModelRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.assertj.core.api.Assertions.*;

class McpCatalogProjectionTest {

    private DomainModelRegistry domainModelRegistry;
    private McpCatalogProjection projection;
    private StubPluginCatalog catalog;

    @BeforeEach
    void setUp() {
        domainModelRegistry = new DomainModelRegistry();
        catalog = new StubPluginCatalog();
        var executor = new NoOpPluginExecutor();
        projection = new McpCatalogProjection(
            catalog, domainModelRegistry, null,
            List.of(executor), List.of("step.primitive", "playbook"));
    }

    @Test
    void startupProjectsMatchingManifests() {
        catalog.add(stepPrimitive("rest-call"));
        catalog.add(stepPrimitive("send-email"));
        projection.onCatalogStartupComplete(new CatalogStartupComplete(2));
        assertThat(projection.projectedToolNames())
            .containsExactlyInAnyOrder("step_rest_call", "step_send_email");
    }

    @Test
    void startupCreatesDomainModelGroupedByNamespace() {
        catalog.add(stepPrimitive("rest-call"));
        catalog.add(stepPrimitive("send-email"));
        projection.onCatalogStartupComplete(new CatalogStartupComplete(2));
        var domain = domainModelRegistry.getDomain("step.primitive");
        assertThat(domain).isPresent();
        assertThat(domain.get().operations()).hasSize(2);
    }

    @Test
    void nonProjectedNamespacesAreExcluded() {
        catalog.add(resourceType("monitoring-endpoint"));
        projection.onCatalogStartupComplete(new CatalogStartupComplete(1));
        assertThat(projection.projectedToolNames()).isEmpty();
        assertThat(domainModelRegistry.getDomain("resource.type")).isEmpty();
    }

    @Test
    void nullDescriptionUsesFallbackFormat() {
        catalog.add(stepPrimitive("rest-call", null));
        projection.onCatalogStartupComplete(new CatalogStartupComplete(1));
        var domain = domainModelRegistry.getDomain("step.primitive");
        assertThat(domain).isPresent();
        var op = domain.get().operations().getFirst();
        assertThat(op.summary()).isEqualTo("[step.primitive] rest-call");
    }

    @Test
    void emptyCatalogProducesNoToolsOrDomainModels() {
        projection.onCatalogStartupComplete(new CatalogStartupComplete(0));
        assertThat(projection.projectedToolNames()).isEmpty();
        assertThat(domainModelRegistry.getDomains()).isEmpty();
    }

    @Test
    void lateRegisteredManifestIsProjected() {
        projection.onCatalogStartupComplete(new CatalogStartupComplete(0));
        var manifest = stepPrimitive("new-step");
        projection.onPluginRegistered(new PluginRegisteredEvent(manifest, RegistrationPhase.LATE));
        assertThat(projection.projectedToolNames()).contains("step_new_step");
    }

    @Test
    void lateRegisteredNonProjectedManifestIsIgnored() {
        projection.onCatalogStartupComplete(new CatalogStartupComplete(0));
        var manifest = resourceType("new-resource");
        projection.onPluginRegistered(new PluginRegisteredEvent(manifest, RegistrationPhase.LATE));
        assertThat(projection.projectedToolNames()).isEmpty();
    }

    @Test
    void startupPhaseEventIsIgnored() {
        projection.onCatalogStartupComplete(new CatalogStartupComplete(0));
        var manifest = stepPrimitive("startup-step");
        projection.onPluginRegistered(new PluginRegisteredEvent(manifest, RegistrationPhase.STARTUP));
        assertThat(projection.projectedToolNames()).isEmpty();
    }

    @Test
    void lateRegistrationRebuildsDomainModel() {
        catalog.add(stepPrimitive("existing"));
        projection.onCatalogStartupComplete(new CatalogStartupComplete(1));
        var newManifest = stepPrimitive("new-step");
        projection.onPluginRegistered(new PluginRegisteredEvent(newManifest, RegistrationPhase.LATE));
        var domain = domainModelRegistry.getDomain("step.primitive");
        assertThat(domain).isPresent();
        assertThat(domain.get().operations()).hasSize(2);
    }

    @Test
    void deregisteredToolIsRemoved() {
        catalog.add(stepPrimitive("rest-call"));
        projection.onCatalogStartupComplete(new CatalogStartupComplete(1));
        projection.onPluginDeregistered(new PluginDeregisteredEvent(
            new PluginIdentity("rest-call", "1", null)));
        assertThat(projection.projectedToolNames()).doesNotContain("step_rest_call");
    }

    @Test
    void deregistrationRebuildsDomainModel() {
        catalog.add(stepPrimitive("rest-call"));
        catalog.add(stepPrimitive("send-email"));
        projection.onCatalogStartupComplete(new CatalogStartupComplete(2));
        projection.onPluginDeregistered(new PluginDeregisteredEvent(
            new PluginIdentity("rest-call", "1", null)));
        var domain = domainModelRegistry.getDomain("step.primitive");
        assertThat(domain).isPresent();
        assertThat(domain.get().operations()).hasSize(1);
    }

    @Test
    void removingLastToolInNamespaceRemovesDomainModel() {
        catalog.add(stepPrimitive("rest-call"));
        projection.onCatalogStartupComplete(new CatalogStartupComplete(1));
        projection.onPluginDeregistered(new PluginDeregisteredEvent(
            new PluginIdentity("rest-call", "1", null)));
        assertThat(domainModelRegistry.getDomain("step.primitive")).isEmpty();
    }

    // --- Test helpers ---

    static PluginManifest stepPrimitive(String name) {
        return stepPrimitive(name, "Step: " + name);
    }

    static PluginManifest stepPrimitive(String name, String description) {
        var cap = new Capability("step.primitive", name, "1");
        return new PluginManifest(
            new PluginIdentity(name, "1", null),
            new PluginCapabilities(List.of(cap), List.of()),
            new PluginDiscoverability(description, List.of(), List.of(), null, null),
            new PluginContent(ContentMode.REFERENCED, "java", null),
            new PluginLifecycle(LifecycleStatus.ACTIVE, null));
    }

    static PluginManifest resourceType(String name) {
        var cap = new Capability("resource.type", name, "1");
        return new PluginManifest(
            new PluginIdentity(name, "1", null),
            new PluginCapabilities(List.of(cap), List.of()),
            new PluginDiscoverability("desc", List.of(), List.of(), null, null),
            new PluginContent(ContentMode.REFERENCED, "java", null),
            new PluginLifecycle(LifecycleStatus.ACTIVE, null));
    }
}
