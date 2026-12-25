package io.casehub.platform.agent.guardrail;

import io.casehub.platform.agent.ResponseFormat;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class GuardrailContextTest {

    @Test
    void createWithAllFields() {
        var ctx = new GuardrailContext("system", "user", "claude-3", ResponseFormat.TEXT);
        assertEquals("system", ctx.systemPrompt());
        assertEquals("user", ctx.userPrompt());
        assertEquals("claude-3", ctx.model());
        assertEquals(ResponseFormat.TEXT, ctx.responseFormat());
    }

    @Test
    void createWithNulls() {
        var ctx = new GuardrailContext(null, "user", null, null);
        assertNull(ctx.systemPrompt());
        assertEquals("user", ctx.userPrompt());
        assertNull(ctx.model());
        assertNull(ctx.responseFormat());
    }
}
