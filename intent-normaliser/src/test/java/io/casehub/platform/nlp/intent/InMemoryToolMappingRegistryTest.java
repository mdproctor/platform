package io.casehub.platform.nlp.intent;

import io.casehub.platform.api.nlp.ToolMapping;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InMemoryToolMappingRegistryTest {

    @Test
    void registerAndResolve() {
        var registry = new InMemoryToolMappingRegistry();
        var mapping = new ToolMapping("pay-bill", "household:finance",
                "make_payment", Map.of());
        registry.register(mapping);
        var resolved = registry.resolve("pay-bill", "household:finance");
        assertTrue(resolved.isPresent());
        assertEquals("make_payment", resolved.get().toolName());
    }

    @Test
    void resolveUnknownReturnsEmpty() {
        var registry = new InMemoryToolMappingRegistry();
        assertTrue(registry.resolve("unknown", "ns").isEmpty());
    }

    @Test
    void allMappingsFiltersByNamespace() {
        var registry = new InMemoryToolMappingRegistry();
        registry.register(new ToolMapping("a", "ns1", "tool_a", Map.of()));
        registry.register(new ToolMapping("b", "ns2", "tool_b", Map.of()));
        assertEquals(1, registry.allMappings("ns1").size());
        assertEquals(0, registry.allMappings("ns3").size());
    }

    @Test
    void registerOverwritesPreviousMapping() {
        var registry = new InMemoryToolMappingRegistry();
        registry.register(new ToolMapping("a", "ns1", "tool_v1", Map.of()));
        registry.register(new ToolMapping("a", "ns1", "tool_v2", Map.of()));
        var resolved = registry.resolve("a", "ns1");
        assertTrue(resolved.isPresent());
        assertEquals("tool_v2", resolved.get().toolName());
    }

    @Test
    void rejectsNullMapping() {
        var registry = new InMemoryToolMappingRegistry();
        org.junit.jupiter.api.Assertions.assertThrows(NullPointerException.class,
                () -> registry.register(null));
    }
}
