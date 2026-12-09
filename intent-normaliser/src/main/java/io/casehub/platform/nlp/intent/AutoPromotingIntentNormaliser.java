package io.casehub.platform.nlp.intent;

import io.casehub.platform.api.nlp.ConfidenceScore;
import io.casehub.platform.api.nlp.IntentFeedback;
import io.casehub.platform.api.nlp.IntentNormaliser;
import io.casehub.platform.api.nlp.IntentResolution;
import jakarta.annotation.Priority;
import jakarta.decorator.Decorator;
import jakarta.decorator.Delegate;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;

@Decorator
@Priority(jakarta.interceptor.Interceptor.Priority.APPLICATION + 100)
public class AutoPromotingIntentNormaliser implements IntentNormaliser {

    private final IntentNormaliser delegate;
    private final IntentFeedback feedback;
    private final boolean enabled;
    private final ConfidenceScore.ConfidenceBand minBand;

    @Inject
    public AutoPromotingIntentNormaliser(
            @Delegate IntentNormaliser delegate,
            IntentFeedback feedback,
            @ConfigProperty(name = "casehub.intent.auto-promote.enabled",
                    defaultValue = "true") boolean enabled,
            @ConfigProperty(name = "casehub.intent.auto-promote.min-band",
                    defaultValue = "AUTO_EXECUTE") ConfidenceScore.ConfidenceBand minBand) {
        this.delegate = delegate;
        this.feedback = feedback;
        this.enabled = enabled;
        this.minBand = minBand;
    }

    @Override
    public IntentResolution resolve(final String text, final String namespace) {
        IntentResolution result = delegate.resolve(text, namespace);
        if (enabled && result instanceof IntentResolution.Resolved resolved
                && resolved.confidence().band().ordinal() <= minBand.ordinal()) {
            feedback.confirm(resolved, text);
        }
        return result;
    }
}
