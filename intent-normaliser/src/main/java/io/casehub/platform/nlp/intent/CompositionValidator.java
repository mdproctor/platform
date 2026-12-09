package io.casehub.platform.nlp.intent;

import io.casehub.platform.api.nlp.IntentRegistry;
import io.casehub.template.registry.CollisionDetector;
import io.casehub.template.registry.UnifiedTemplateRegistry;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public class CompositionValidator {

    private final IntentRegistry intentRegistry;
    private final UnifiedTemplateRegistry templateRegistry;
    private final double minCoherence;

    public CompositionValidator(IntentRegistry intentRegistry,
                                 UnifiedTemplateRegistry templateRegistry,
                                 double minCoherence) {
        this.intentRegistry = Objects.requireNonNull(intentRegistry);
        this.templateRegistry = Objects.requireNonNull(templateRegistry);
        this.minCoherence = minCoherence;
    }

    public ValidationResult validate(CompoundCandidate candidate,
                                      CompoundEvaluation evaluation,
                                      List<String> variations) {
        List<String> failures = new ArrayList<>();

        checkComponentsRegistered(candidate, failures);
        checkCoherence(evaluation, failures);
        checkCollisions(candidate, variations, failures);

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
}
