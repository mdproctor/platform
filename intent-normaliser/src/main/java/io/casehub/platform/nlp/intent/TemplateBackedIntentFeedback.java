package io.casehub.platform.nlp.intent;

import io.casehub.platform.api.nlp.IntentFeedback;
import io.casehub.platform.api.nlp.IntentResolution;
import io.casehub.platform.api.nlp.VariationCorpusRegistry;
import io.casehub.template.registry.CollisionDetector;
import io.casehub.template.registry.UnifiedTemplateRegistry;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.logging.Logger;

@ApplicationScoped
public class TemplateBackedIntentFeedback implements IntentFeedback {

    private static final Logger LOG = Logger.getLogger(TemplateBackedIntentFeedback.class.getName());

    private final VariationCorpusRegistry corpusRegistry;
    private final UnifiedTemplateRegistry templateRegistry;
    private final IntentMetrics metrics;

    @Inject
    public TemplateBackedIntentFeedback(final VariationCorpusRegistry corpusRegistry,
                                        final UnifiedTemplateRegistry templateRegistry,
                                        final IntentMetrics metrics) {
        this.corpusRegistry = Objects.requireNonNull(corpusRegistry, "corpusRegistry");
        this.templateRegistry = Objects.requireNonNull(templateRegistry, "templateRegistry");
        this.metrics = Objects.requireNonNull(metrics, "metrics");
    }

    @Override
    public void confirm(final IntentResolution.Resolved resolved, final String originalText) {
        Objects.requireNonNull(resolved, "resolved");
        Objects.requireNonNull(originalText, "originalText");

        String namespace = resolved.intent().namespace();
        String intentName = resolved.intent().name();

        List<CollisionDetector.Collision> collisions = CollisionDetector.detect(
                List.of(originalText), Map.of(), namespace, intentName, templateRegistry);

        if (!collisions.isEmpty()) {
            CollisionDetector.Collision first = collisions.get(0);
            LOG.warning("Collision detected — variation '" + originalText
                    + "' for intent '" + intentName + "' matches '"
                    + first.collidingTemplate() + "' in namespace '"
                    + first.collidingNamespace() + "' — registration rejected");
            metrics.recordRejection(namespace);
            return;
        }

        corpusRegistry.resolve(namespace)
                .ifPresentOrElse(
                        corpus -> {
                            corpus.register(intentName, Set.of(originalText));
                            metrics.recordPromotion(namespace);
                        },
                        () -> LOG.warning("No variation corpus for namespace '"
                                + namespace + "' — skipping confirmation of '" + intentName + "'"));
    }
}
