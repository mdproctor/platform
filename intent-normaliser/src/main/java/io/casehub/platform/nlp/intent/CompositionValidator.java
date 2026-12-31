package io.casehub.platform.nlp.intent;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.casehub.platform.api.nlp.IntentRegistry;
import io.casehub.template.registry.CollisionDetector;
import io.casehub.template.registry.UnifiedTemplateRegistry;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;

public class CompositionValidator {

    private static final Logger LOG = Logger.getLogger(CompositionValidator.class.getName());
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final IntentRegistry intentRegistry;
    private final UnifiedTemplateRegistry templateRegistry;
    private final double minCoherence;
    private final io.casehub.platform.api.nlp.LlmInvoker llmInvoker;

    public CompositionValidator(IntentRegistry intentRegistry,
                                 UnifiedTemplateRegistry templateRegistry,
                                 double minCoherence,
                                 io.casehub.platform.api.nlp.LlmInvoker llmInvoker) {
        this.intentRegistry = Objects.requireNonNull(intentRegistry);
        this.templateRegistry = Objects.requireNonNull(templateRegistry);
        this.minCoherence = minCoherence;
        this.llmInvoker = llmInvoker;
    }

    public ValidationResult validate(CompoundCandidate candidate,
                                      CompoundEvaluation evaluation,
                                      List<String> variations) {
        List<String> failures = new ArrayList<>();

        checkComponentsRegistered(candidate, failures);
        checkCoherence(evaluation, failures);
        checkCollisions(candidate, variations, failures);
        checkParameterSafety(candidate, failures);
        checkBoundedness(candidate, failures);

        if (failures.isEmpty()) {
            return ValidationResult.success();
        }
        return ValidationResult.failure(failures);
    }

    private void checkComponentsRegistered(CompoundCandidate candidate, List<String> failures) {
        String ns = candidate.namespace();
        for (var comp : candidate.components()) {
            if (intentRegistry.resolve(comp.intentName(), ns).isEmpty()) {
                failures.add("component '" + comp.intentName()
                    + "' not registered in namespace '" + ns
                    + "' — must exist in IntentRegistry for both namespace scope and mechanical authority");
            }
        }
    }

    private void checkCoherence(CompoundEvaluation evaluation, List<String> failures) {
        if (evaluation.coherence() < minCoherence) {
            failures.add("coherence: " + evaluation.coherence()
                + " below minimum " + minCoherence);
        }
    }

    private void checkCollisions(CompoundCandidate candidate,
                                  List<String> variations, List<String> failures) {
        if (variations == null || variations.isEmpty()) return;
        List<CollisionDetector.Collision> collisions = CollisionDetector.detect(
            variations, Map.of(), candidate.namespace(), "__composition_candidate__",
            templateRegistry);
        for (var collision : collisions) {
            failures.add("collision: variation '" + collision.variation()
                + "' collides with '" + collision.collidingTemplate()
                + "' in namespace '" + collision.collidingNamespace() + "'");
        }
    }

    private void checkParameterSafety(CompoundCandidate candidate, List<String> failures) {
        if (llmInvoker == null) {
            failures.add("parameter safety: LLM unavailable — cannot evaluate parameter conflicts");
            return;
        }
        var componentParams = new LinkedHashMap<String, Set<String>>();
        for (var comp : candidate.components()) {
            intentRegistry.resolve(comp.intentName(), candidate.namespace())
                .ifPresent(intent -> componentParams.put(comp.intentName(), intent.parameters()));
        }
        if (componentParams.isEmpty()) return;

        String systemPrompt = "You evaluate parameter compatibility between component intents "
            + "in a compound intent. Return JSON only, no markdown: "
            + "{\"safe\": true/false, \"reason\": \"one sentence explanation\"}";
        String userPrompt = "Components: " + componentParams + ", mode: " + candidate.mode()
            + ". Are the parameters compatible? Check for: naming conflicts "
            + "(same parameter name with different semantics across components), "
            + "dependency wiring (for SEQUENTIAL mode: does step N's output feed step N+1's input?).";
        var parsed = invokeLlm(systemPrompt, userPrompt, "safe");
        if (!parsed.result()) {
            failures.add("parameter safety: " + parsed.reason());
        }
    }

    private void checkBoundedness(CompoundCandidate candidate, List<String> failures) {
        if (llmInvoker == null) {
            failures.add("boundedness: LLM unavailable — cannot evaluate side effects");
            return;
        }
        var names = candidate.components().stream()
            .map(ComponentRef::intentName).toList();

        String systemPrompt = "You evaluate whether a compound intent creates unbounded side effects. "
            + "Return JSON only, no markdown: "
            + "{\"bounded\": true/false, \"reason\": \"one sentence explanation\"}";
        String userPrompt = "Compound intent: " + names + " (mode: " + candidate.mode()
            + "). Does this composition create unbounded side effects? "
            + "Unbounded example: 'transfer all then close account'. "
            + "Bounded example: 'transfer £50 then notify'.";
        var parsed = invokeLlm(systemPrompt, userPrompt, "bounded");
        if (!parsed.result()) {
            failures.add("boundedness: " + parsed.reason());
        }
    }

    private ParsedCheck invokeLlm(String systemPrompt, String userPrompt, String field) {
        try {
            String response = llmInvoker.invoke(systemPrompt, userPrompt, Duration.ofSeconds(30));
            return parseJsonBoolean(response, field);
        } catch (Exception e) {
            LOG.log(Level.WARNING, "LLM validation check failed", e);
            return new ParsedCheck(false, "LLM evaluation failed — " + e.getMessage());
        }
    }

    private record ParsedCheck(boolean result, String reason) {}

    private static ParsedCheck parseJsonBoolean(String json, String field) {
        if (json == null || json.isBlank()) {
            return new ParsedCheck(false, "empty LLM response");
        }
        json = json.strip();
        if (json.startsWith("```")) {
            json = json.replaceAll("```json\\s*", "").replaceAll("```\\s*$", "").strip();
        }
        try {
            var tree = MAPPER.readTree(json);
            boolean value = tree.path(field).asBoolean(false);
            String reason = tree.path("reason").asText("no reason given");
            return new ParsedCheck(value, reason);
        } catch (Exception e) {
            return new ParsedCheck(false, "failed to parse LLM response: " + e.getMessage());
        }
    }
}
