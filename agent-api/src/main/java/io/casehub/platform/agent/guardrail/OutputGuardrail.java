package io.casehub.platform.agent.guardrail;

@FunctionalInterface
public interface OutputGuardrail {
    GuardrailResult validate(String response, GuardrailContext originalContext);
}
