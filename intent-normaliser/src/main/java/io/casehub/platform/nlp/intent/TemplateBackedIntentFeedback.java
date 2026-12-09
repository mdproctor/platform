package io.casehub.platform.nlp.intent;

import io.casehub.platform.api.nlp.IntentFeedback;
import io.casehub.platform.api.nlp.IntentResolution;
import io.casehub.platform.api.nlp.VariationCorpusRegistry;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import java.util.Objects;
import java.util.Set;
import java.util.logging.Logger;

@ApplicationScoped
public class TemplateBackedIntentFeedback implements IntentFeedback {

    private static final Logger LOG = Logger.getLogger(TemplateBackedIntentFeedback.class.getName());

    private final VariationCorpusRegistry corpusRegistry;

    @Inject
    public TemplateBackedIntentFeedback(final VariationCorpusRegistry corpusRegistry) {
        this.corpusRegistry = Objects.requireNonNull(corpusRegistry, "corpusRegistry");
    }

    @Override
    public void confirm(final IntentResolution.Resolved resolved, final String originalText) {
        Objects.requireNonNull(resolved, "resolved");
        Objects.requireNonNull(originalText, "originalText");

        String namespace = resolved.intent().namespace();
        String intentName = resolved.intent().name();

        corpusRegistry.resolve(namespace)
                .ifPresentOrElse(
                        corpus -> corpus.register(intentName, Set.of(originalText)),
                        () -> LOG.warning("No variation corpus for namespace '"
                                + namespace + "' — skipping confirmation of '" + intentName + "'"));
    }
}
