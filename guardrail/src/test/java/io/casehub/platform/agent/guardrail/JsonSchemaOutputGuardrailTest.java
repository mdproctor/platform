package io.casehub.platform.agent.guardrail;

import io.casehub.platform.agent.ResponseFormat;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class JsonSchemaOutputGuardrailTest {

    private final JsonSchemaOutputGuardrail guardrail = new JsonSchemaOutputGuardrail();

    @Test
    void passesWhenNoResponseFormat() {
        var context = new GuardrailContext("sys", "user", null, null);
        var result = guardrail.validate("{}", context);
        assertThat(result).isInstanceOf(GuardrailResult.Pass.class);
    }

    @Test
    void passesWhenTextFormat() {
        var context = new GuardrailContext("sys", "user", null, null);
        var result = guardrail.validate("plain text", context);
        assertThat(result).isInstanceOf(GuardrailResult.Pass.class);
    }

    @Test
    void passesWhenValidJson() {
        var context = new GuardrailContext("sys", "user", null,
            ResponseFormat.json("test", "{\"type\":\"object\"}"));
        var result = guardrail.validate("{\"name\":\"Alice\"}", context);
        assertThat(result).isInstanceOf(GuardrailResult.Pass.class);
    }

    @Test
    void failsWhenInvalidJson() {
        var context = new GuardrailContext("sys", "user", null,
            ResponseFormat.json("test", "{\"type\":\"object\"}"));
        var result = guardrail.validate("not json at all", context);
        assertThat(result).isInstanceOf(GuardrailResult.Fail.class);
        assertThat(((GuardrailResult.Fail) result).reason()).contains("not valid JSON");
    }
}
