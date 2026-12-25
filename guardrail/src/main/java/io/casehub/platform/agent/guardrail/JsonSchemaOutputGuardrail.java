package io.casehub.platform.agent.guardrail;

import io.casehub.platform.agent.ResponseFormatType;
import jakarta.enterprise.context.ApplicationScoped;

@ApplicationScoped
public class JsonSchemaOutputGuardrail implements OutputGuardrail {

    private static final com.fasterxml.jackson.databind.ObjectMapper MAPPER =
        new com.fasterxml.jackson.databind.ObjectMapper();

    @Override
    public GuardrailResult validate(String response, GuardrailContext originalContext) {
        if (originalContext.responseFormat() == null
            || originalContext.responseFormat().type() == ResponseFormatType.TEXT) {
            return new GuardrailResult.Pass();
        }
        try {
            MAPPER.readTree(response);
            return new GuardrailResult.Pass();
        } catch (Exception e) {
            return new GuardrailResult.Fail("Response is not valid JSON: " + e.getMessage());
        }
    }
}
