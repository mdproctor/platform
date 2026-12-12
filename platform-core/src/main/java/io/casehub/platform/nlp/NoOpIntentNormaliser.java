package io.casehub.platform.nlp;

import io.casehub.platform.api.nlp.IntentNormaliser;
import io.casehub.platform.api.nlp.IntentResolution;

public class NoOpIntentNormaliser implements IntentNormaliser {

    @Override
    public IntentResolution resolve(String text, String namespace) {
        return new IntentResolution.Unresolved(text);
    }
}
