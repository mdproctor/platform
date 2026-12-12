package io.casehub.platform.agent;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

class AgentEventTest {

    // ── ThinkingDelta ────────────────────────────────────────────────────────

    @Test
    void thinkingDelta_carriesText() {
        var delta = new AgentEvent.ThinkingDelta("reasoning");
        assertThat(delta.text()).isEqualTo("reasoning");
    }

    @Test
    void thinkingDelta_rejectsNull() {
        assertThatIllegalArgumentException()
            .isThrownBy(() -> new AgentEvent.ThinkingDelta(null));
    }

    @Test
    void thinkingDelta_rejectsEmpty() {
        assertThatIllegalArgumentException()
            .isThrownBy(() -> new AgentEvent.ThinkingDelta(""));
    }

    // ── ToolCallDelta ────────────────────────────────────────────────────────

    @Test
    void toolCallDelta_carriesAllFields() {
        var delta = new AgentEvent.ToolCallDelta(0, "call_1", "get_weather", "{\"ci");
        assertThat(delta.index()).isZero();
        assertThat(delta.id()).isEqualTo("call_1");
        assertThat(delta.name()).isEqualTo("get_weather");
        assertThat(delta.partialArguments()).isEqualTo("{\"ci");
    }

    @Test
    void toolCallDelta_allowsNullId() {
        var delta = new AgentEvent.ToolCallDelta(0, null, "tool", "{");
        assertThat(delta.id()).isNull();
    }

    @Test
    void toolCallDelta_rejectsNegativeIndex() {
        assertThatIllegalArgumentException()
            .isThrownBy(() -> new AgentEvent.ToolCallDelta(-1, "id", "tool", "{"));
    }

    @Test
    void toolCallDelta_rejectsNullName() {
        assertThatIllegalArgumentException()
            .isThrownBy(() -> new AgentEvent.ToolCallDelta(0, "id", null, "{"));
    }

    @Test
    void toolCallDelta_rejectsBlankName() {
        assertThatIllegalArgumentException()
            .isThrownBy(() -> new AgentEvent.ToolCallDelta(0, "id", "  ", "{"));
    }

    @Test
    void toolCallDelta_rejectsNullPartialArguments() {
        assertThatIllegalArgumentException()
            .isThrownBy(() -> new AgentEvent.ToolCallDelta(0, "id", "tool", null));
    }

    @Test
    void toolCallDelta_rejectsEmptyPartialArguments() {
        assertThatIllegalArgumentException()
            .isThrownBy(() -> new AgentEvent.ToolCallDelta(0, "id", "tool", ""));
    }

    // ── ToolCallComplete ─────────────────────────────────────────────────────

    @Test
    void toolCallComplete_carriesAllFields() {
        var complete = new AgentEvent.ToolCallComplete(0, "call_1", "get_weather", "{\"city\":\"Munich\"}");
        assertThat(complete.index()).isZero();
        assertThat(complete.id()).isEqualTo("call_1");
        assertThat(complete.name()).isEqualTo("get_weather");
        assertThat(complete.arguments()).isEqualTo("{\"city\":\"Munich\"}");
    }

    @Test
    void toolCallComplete_allowsNullId() {
        var complete = new AgentEvent.ToolCallComplete(0, null, "tool", "{}");
        assertThat(complete.id()).isNull();
    }

    @Test
    void toolCallComplete_rejectsNegativeIndex() {
        assertThatIllegalArgumentException()
            .isThrownBy(() -> new AgentEvent.ToolCallComplete(-1, "id", "tool", "{}"));
    }

    @Test
    void toolCallComplete_rejectsNullName() {
        assertThatIllegalArgumentException()
            .isThrownBy(() -> new AgentEvent.ToolCallComplete(0, "id", null, "{}"));
    }

    @Test
    void toolCallComplete_rejectsBlankName() {
        assertThatIllegalArgumentException()
            .isThrownBy(() -> new AgentEvent.ToolCallComplete(0, "id", " ", "{}"));
    }

    @Test
    void toolCallComplete_rejectsNullArguments() {
        assertThatIllegalArgumentException()
            .isThrownBy(() -> new AgentEvent.ToolCallComplete(0, "id", "tool", null));
    }

    @Test
    void toolCallComplete_rejectsEmptyArguments() {
        assertThatIllegalArgumentException()
            .isThrownBy(() -> new AgentEvent.ToolCallComplete(0, "id", "tool", ""));
    }

    // ── ToolResult ───────────────────────────────────────────────────────────

    @Test
    void toolResult_carriesAllFields() {
        var result = new AgentEvent.ToolResult("call_1", "{\"temp\":22}", false);
        assertThat(result.toolCallId()).isEqualTo("call_1");
        assertThat(result.content()).isEqualTo("{\"temp\":22}");
        assertThat(result.isError()).isFalse();
    }

    @Test
    void toolResult_allowsNullToolCallId() {
        var result = new AgentEvent.ToolResult(null, "output", false);
        assertThat(result.toolCallId()).isNull();
    }

    @Test
    void toolResult_allowsEmptyContent() {
        var result = new AgentEvent.ToolResult("id", "", false);
        assertThat(result.content()).isEmpty();
    }

    @Test
    void toolResult_rejectsNullContent() {
        assertThatIllegalArgumentException()
            .isThrownBy(() -> new AgentEvent.ToolResult("id", null, false));
    }

    @Test
    void toolResult_errorFlag() {
        var result = new AgentEvent.ToolResult("call_1", "timeout", true);
        assertThat(result.isError()).isTrue();
    }

    // ── TextDelta (existing — verify unchanged v1 contract) ──────────────────

    @Test
    void textDelta_allowsEmptyText() {
        var delta = new AgentEvent.TextDelta("");
        assertThat(delta.text()).isEmpty();
    }

// ── InvocationComplete ───────────────────────────────────────────────────

    @Test
    void invocationComplete_withRoutingAddsBackendInfo() {
        var ic = new AgentEvent.InvocationComplete(
                100, 50, 0, 0, 0, 0.01, 1000L, 900L, "s1", 1, false, null, null);
        var routed = ic.withRouting("ollama", "default");
        assertThat(routed.backendKey()).isEqualTo("ollama");
        assertThat(routed.instanceId()).isEqualTo("default");
        assertThat(routed.inputTokens()).isEqualTo(100);
        assertThat(routed.outputTokens()).isEqualTo(50);
        assertThat(routed.isError()).isFalse();
    }

    @Test
    void invocationComplete_withRoutingPreservesAllFields() {
        var ic = new AgentEvent.InvocationComplete(
                10, 20, 5, 3, 2, 0.05, 500L, 400L, "sess", 3, true, null, null);
        var routed = ic.withRouting("claude", "vertex-1");
        assertThat(routed.thinkingTokens()).isEqualTo(5);
        assertThat(routed.cacheReadTokens()).isEqualTo(3);
        assertThat(routed.totalCostUsd()).isEqualTo(0.05);
        assertThat(routed.sessionId()).isEqualTo("sess");
        assertThat(routed.numTurns()).isEqualTo(3);
        assertThat(routed.isError()).isTrue();
        assertThat(routed.backendKey()).isEqualTo("claude");
        assertThat(routed.instanceId()).isEqualTo("vertex-1");
    }

    // ── ReflexResolved ──────────────────────────────────────────────────────

    @Test
    void reflexResolved_carriesAllFields() {
        var event = new AgentEvent.ReflexResolved(
                "get_balance", "{}", "household:finance", "check-balance", 0.98);
        assertThat(event.toolName()).isEqualTo("get_balance");
        assertThat(event.arguments()).isEqualTo("{}");
        assertThat(event.namespace()).isEqualTo("household:finance");
        assertThat(event.intentName()).isEqualTo("check-balance");
        assertThat(event.score()).isEqualTo(0.98);
    }

    @Test
    void reflexResolved_allowsEmptyArguments() {
        var event = new AgentEvent.ReflexResolved(
                "get_status", "", "test:ns", "status", 1.0);
        assertThat(event.arguments()).isEmpty();
    }

    @Test
    void reflexResolved_rejectsNullToolName() {
        assertThatIllegalArgumentException()
            .isThrownBy(() -> new AgentEvent.ReflexResolved(
                    null, "{}", "ns", "intent", 0.9));
    }

    @Test
    void reflexResolved_rejectsBlankToolName() {
        assertThatIllegalArgumentException()
            .isThrownBy(() -> new AgentEvent.ReflexResolved(
                    " ", "{}", "ns", "intent", 0.9));
    }

    @Test
    void reflexResolved_rejectsNullArguments() {
        assertThatIllegalArgumentException()
            .isThrownBy(() -> new AgentEvent.ReflexResolved(
                    "tool", null, "ns", "intent", 0.9));
    }

    @Test
    void reflexResolved_rejectsNullNamespace() {
        assertThatIllegalArgumentException()
            .isThrownBy(() -> new AgentEvent.ReflexResolved(
                    "tool", "{}", null, "intent", 0.9));
    }

    @Test
    void reflexResolved_rejectsNullIntentName() {
        assertThatIllegalArgumentException()
            .isThrownBy(() -> new AgentEvent.ReflexResolved(
                    "tool", "{}", "ns", null, 0.9));
    }

    @Test
    void reflexResolved_rejectsScoreAboveOne() {
        assertThatIllegalArgumentException()
            .isThrownBy(() -> new AgentEvent.ReflexResolved(
                    "tool", "{}", "ns", "intent", 1.1));
    }

    @Test
    void reflexResolved_rejectsNegativeScore() {
        assertThatIllegalArgumentException()
            .isThrownBy(() -> new AgentEvent.ReflexResolved(
                    "tool", "{}", "ns", "intent", -0.1));
    }

    @Test
    void reflexResolved_isAgentEvent() {
        AgentEvent event = new AgentEvent.ReflexResolved(
                "tool", "{}", "ns", "intent", 0.95);
        assertThat(event).isInstanceOf(AgentEvent.class);
    }
}
