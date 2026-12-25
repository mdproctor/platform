package io.casehub.platform.agent.guardrail;

import io.casehub.platform.agent.ResponseFormat;

public record GuardrailContext(
        String systemPrompt,
        String userPrompt,
        String model,
        ResponseFormat responseFormat
) {}
