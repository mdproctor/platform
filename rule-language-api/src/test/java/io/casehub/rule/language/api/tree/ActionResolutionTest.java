package io.casehub.rule.language.api.tree;

import io.casehub.rule.language.api.ActionId;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ActionResolutionTest {

    @Test
    void compiled_wraps_action() {
        var action = new Action(new ActionId("escalate"), Map.of());
        var resolution = new ActionResolution.Compiled(action);
        assertEquals(action, resolution.action());
    }

    @Test
    void mcp_normalised_stores_tool_mapping() {
        var resolution = new ActionResolution.McpNormalised(
                "household_toggleLight",
                Map.of("roomId", "$0", "state", "on"),
                "turn on the lights");
        assertEquals("household_toggleLight", resolution.toolName());
        assertEquals("$0", resolution.parameterTemplate().get("roomId"));
        assertEquals("turn on the lights", resolution.sourceText());
    }

    @Test
    void mcp_normalised_rejects_null_tool_name() {
        assertThrows(NullPointerException.class, () ->
                new ActionResolution.McpNormalised(null, Map.of(), "text"));
    }

    @Test
    void mcp_normalised_defensively_copies_template() {
        var mutable = new HashMap<String, String>();
        mutable.put("key", "val");
        var resolution = new ActionResolution.McpNormalised("tool", mutable, "text");
        mutable.put("extra", "val2");
        assertFalse(resolution.parameterTemplate().containsKey("extra"));
    }

    @Test
    void sealed_exhaustive_switch() {
        ActionResolution resolution = new ActionResolution.Compiled(
                new Action(new ActionId("test"), Map.of()));
        String result = switch (resolution) {
            case ActionResolution.Compiled c -> "compiled:" + c.action().id().id();
            case ActionResolution.McpNormalised m -> "mcp:" + m.toolName();
        };
        assertEquals("compiled:test", result);
    }
}
