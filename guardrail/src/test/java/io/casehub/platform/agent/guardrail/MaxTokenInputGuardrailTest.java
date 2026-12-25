package io.casehub.platform.agent.guardrail;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class MaxTokenInputGuardrailTest {

    @Test
    void passesWhenUnderLimit() {
        var guardrail = new MaxTokenInputGuardrail();
        guardrail.maxTokens = 1000;
        var context = new GuardrailContext("system prompt", "short user prompt", null, null);
        var result = guardrail.validate(context);
        assertThat(result).isInstanceOf(GuardrailResult.Pass.class);
    }

    @Test
    void failsWhenOverLimit() {
        var guardrail = new MaxTokenInputGuardrail();
        guardrail.maxTokens = 5;
        var context = new GuardrailContext("a very long system prompt that exceeds the tiny limit", "and a user prompt too", null, null);
        var result = guardrail.validate(context);
        assertThat(result).isInstanceOf(GuardrailResult.Fail.class);
        assertThat(((GuardrailResult.Fail) result).reason()).contains("exceeds maximum token limit");
    }

    @Test
    void handlesNullSystemPromptGracefully() {
        var guardrail = new MaxTokenInputGuardrail();
        guardrail.maxTokens = 1000;
        var context = new GuardrailContext(null, "user", null, null);
        var result = guardrail.validate(context);
        assertThat(result).isInstanceOf(GuardrailResult.Pass.class);
    }
}
