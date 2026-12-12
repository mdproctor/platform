package io.casehub.platform.nlp.intent;

import io.casehub.platform.api.nlp.AtomicIntent;
import io.casehub.platform.api.nlp.IntentNormaliser;
import io.casehub.platform.api.nlp.IntentRegistry;
import io.casehub.platform.api.nlp.IntentResolution;
import io.casehub.platform.api.nlp.ToolMapping;
import io.casehub.platform.api.nlp.ToolMappingRegistry;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

public class ReflexEvaluator {

    private final IntentNormaliser normaliser;
    private final ToolMappingRegistry toolMappingRegistry;
    private final IntentRegistry intentRegistry;

    public ReflexEvaluator(IntentNormaliser normaliser,
                           ToolMappingRegistry toolMappingRegistry,
                           IntentRegistry intentRegistry) {
        this.normaliser = Objects.requireNonNull(normaliser, "normaliser");
        this.toolMappingRegistry = Objects.requireNonNull(toolMappingRegistry, "toolMappingRegistry");
        this.intentRegistry = Objects.requireNonNull(intentRegistry, "intentRegistry");
    }

    public ReflexDecision evaluate(String text, List<String> namespaces) {
        Objects.requireNonNull(text, "text");
        Objects.requireNonNull(namespaces, "namespaces");

        for (String namespace : namespaces) {
            IntentResolution resolution = normaliser.resolve(text, namespace);
            ReflexDecision decision = evaluateResolution(resolution, namespace);
            if (decision != null) return decision;
        }
        return new ReflexDecision.Fallthrough();
    }

    private ReflexDecision evaluateResolution(IntentResolution resolution, String namespace) {
        return switch (resolution) {
            case IntentResolution.Resolved resolved -> evaluateResolved(resolved, namespace);
            case IntentResolution.Ambiguous ambiguous ->
                    new ReflexDecision.Ambiguous(ambiguous.candidates());
            case IntentResolution.Unresolved u -> null;
            case IntentResolution.OutOfScope o -> null;
        };
    }

    private ReflexDecision evaluateResolved(IntentResolution.Resolved resolved, String namespace) {
        return switch (resolved.confidence().band()) {
            case AUTO_EXECUTE -> evaluateAutoExecute(resolved, namespace);
            case CONFIRM -> new ReflexDecision.Confirm(resolved);
            case ESCALATE -> null;
        };
    }

    private ReflexDecision evaluateAutoExecute(IntentResolution.Resolved resolved, String namespace) {
        Optional<ToolMapping> mapping = toolMappingRegistry.resolve(
                resolved.intent().name(), namespace);
        if (mapping.isEmpty()) return null;

        if (!parametersComplete(resolved, namespace)) {
            return new ReflexDecision.Fallthrough();
        }

        return new ReflexDecision.Execute(resolved, mapping.get());
    }

    private boolean parametersComplete(IntentResolution.Resolved resolved, String namespace) {
        Optional<AtomicIntent> registered = intentRegistry.resolve(
                resolved.intent().name(), namespace);
        if (registered.isEmpty()) return true;
        return resolved.extractedFields().keySet().containsAll(registered.get().parameters());
    }
}
