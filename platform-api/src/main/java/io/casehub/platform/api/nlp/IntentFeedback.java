package io.casehub.platform.api.nlp;

/**
 * Accepts confirmation that a resolved intent was correct, registering the
 * original text as a variation for mechanical matching on future encounters.
 */
@FunctionalInterface
public interface IntentFeedback {

    void confirm(IntentResolution.Resolved resolved, String originalText);

    default void reject(IntentResolution.Resolved resolved, String originalText) {}
}
