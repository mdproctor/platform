package io.casehub.plugin.catalog.core;

import io.casehub.plugin.manifest.*;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.*;

class NoOpPluginExecutorTest {

    private final NoOpPluginExecutor executor = new NoOpPluginExecutor();

    @Test
    void supportsReturnsTrueForAnyManifest() {
        var manifest = manifest("test-plugin", "java");
        assertThat(executor.supports(manifest)).isTrue();
    }

    @Test
    void executeThrowsUnsupportedOperationException() {
        var manifest = manifest("test-plugin", "java");
        assertThatThrownBy(() -> executor.execute(manifest, Map.of()))
            .isInstanceOf(UnsupportedOperationException.class)
            .hasMessageContaining("java");
    }

    @Test
    void exceptionMessageIncludesFormatString() {
        var manifest = manifest("mvel-playbook", "mvel");
        assertThatThrownBy(() -> executor.execute(manifest, Map.of()))
            .isInstanceOf(UnsupportedOperationException.class)
            .hasMessageContaining("mvel");
    }

    private static PluginManifest manifest(String name, String format) {
        return new PluginManifest(
            new PluginIdentity(name, "1", null),
            PluginCapabilities.NONE,
            new PluginDiscoverability("desc", List.of(), List.of(), null, null),
            new PluginContent(ContentMode.REFERENCED, format, null),
            new PluginLifecycle(LifecycleStatus.ACTIVE, null));
    }
}
