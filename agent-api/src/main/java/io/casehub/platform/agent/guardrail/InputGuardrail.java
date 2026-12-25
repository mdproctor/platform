package io.casehub.platform.agent.guardrail;

@FunctionalInterface
public interface InputGuardrail {
    GuardrailResult validate(GuardrailContext context);
}
