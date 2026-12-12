package io.casehub.platform.nlp;

import io.casehub.platform.api.nlp.IntentFeedback;
import io.casehub.platform.api.nlp.IntentResolution;

public class NoOpIntentFeedback implements IntentFeedback {

    @Override
    public void confirm(IntentResolution.Resolved resolved, String originalText) {}
}
