package io.casehub.plugin.catalog.mcp;

import io.casehub.plugin.manifest.*;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.*;

class CatalogToolNameUtilsTest {

    @Test
    void lowercaseHyphenatedNameProducesStepPrefixWithUnderscores() {
        var identity = new PluginIdentity("rest-call", "1", null);
        assertThat(CatalogToolNameUtils.toolName(identity)).isEqualTo("step_rest_call");
    }

    @Test
    void uppercaseNameIsLowercased() {
        var identity = new PluginIdentity("REST-Call", "1", null);
        assertThat(CatalogToolNameUtils.toolName(identity)).isEqualTo("step_rest_call");
    }

    @Test
    void nonAlphanumericCharsAreStripped() {
        var identity = new PluginIdentity("send!email@now", "1", null);
        assertThat(CatalogToolNameUtils.toolName(identity)).isEqualTo("step_sendemailnow");
    }

    @Test
    void dotsAreStripped() {
        var identity = new PluginIdentity("http.get", "1", null);
        assertThat(CatalogToolNameUtils.toolName(identity)).isEqualTo("step_httpget");
    }

    @Test
    void underscoresArePreserved() {
        var identity = new PluginIdentity("rest_call", "1", null);
        assertThat(CatalogToolNameUtils.toolName(identity)).isEqualTo("step_rest_call");
    }

    @Test
    void digitsArePreserved() {
        var identity = new PluginIdentity("step2go", "1", null);
        assertThat(CatalogToolNameUtils.toolName(identity)).isEqualTo("step_step2go");
    }

    @Test
    void singleCharNameProducesValidToolName() {
        var identity = new PluginIdentity("x", "1", null);
        assertThat(CatalogToolNameUtils.toolName(identity)).isEqualTo("step_x");
    }

    @Test
    void stepPrimitiveCapabilityIsProjectedByDefault() {
        var manifest = manifestWithCapability("step.primitive", "rest-call");
        assertThat(CatalogToolNameUtils.isProjected(manifest,
            List.of("step.primitive", "playbook"))).isTrue();
    }

    @Test
    void resourceTypeCapabilityIsNotProjected() {
        var manifest = manifestWithCapability("resource.type", "monitoring-endpoint");
        assertThat(CatalogToolNameUtils.isProjected(manifest,
            List.of("step.primitive", "playbook"))).isFalse();
    }

    @Test
    void manifestWithNoProvidesIsNotProjected() {
        var manifest = new PluginManifest(
            new PluginIdentity("empty", "1", null),
            PluginCapabilities.NONE,
            null, new PluginContent(ContentMode.REFERENCED, "java", null), null);
        assertThat(CatalogToolNameUtils.isProjected(manifest,
            List.of("step.primitive", "playbook"))).isFalse();
    }

    @Test
    void nonDefaultNamespaceProjectedWhenConfigured() {
        var manifest = manifestWithCapability("step.custom", "my-step");
        assertThat(CatalogToolNameUtils.isProjected(manifest,
            List.of("step.custom"))).isTrue();
    }

    @Test
    void namespaceMatchingIsExactNotPrefix() {
        var manifest = manifestWithCapability("step.primitive", "rest-call");
        assertThat(CatalogToolNameUtils.isProjected(manifest,
            List.of("step"))).isFalse();
    }

    private static PluginManifest manifestWithCapability(String namespace, String name) {
        var cap = new Capability(namespace, name, "1");
        var capabilities = new PluginCapabilities(List.of(cap), List.of());
        return new PluginManifest(
            new PluginIdentity(name, "1", null),
            capabilities,
            new PluginDiscoverability("desc", List.of(), List.of(), null, null),
            new PluginContent(ContentMode.REFERENCED, "java", null),
            new PluginLifecycle(LifecycleStatus.ACTIVE, null));
    }
}
