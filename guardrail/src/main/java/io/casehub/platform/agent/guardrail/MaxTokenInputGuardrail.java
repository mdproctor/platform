package io.casehub.platform.agent.guardrail;

import jakarta.enterprise.context.ApplicationScoped;
import org.eclipse.microprofile.config.inject.ConfigProperty;

@ApplicationScoped
public class MaxTokenInputGuardrail implements InputGuardrail {

    @ConfigProperty(name = "casehub.guardrail.max-input-tokens", defaultValue = "100000")
    int maxTokens;

    @Override
    public GuardrailResult validate(GuardrailContext context) {
        int charCount = context.userPrompt().length()
                        + (context.systemPrompt() != null ? context.systemPrompt().length() : 0);
        int estimatedTokens = charCount / 4;
        if (estimatedTokens > maxTokens) {
            return new GuardrailResult.Fail(
                    "Input exceeds maximum token limit: estimated " + estimatedTokens + " > " + maxTokens);
        }
        return new GuardrailResult.Pass();
    }
}
