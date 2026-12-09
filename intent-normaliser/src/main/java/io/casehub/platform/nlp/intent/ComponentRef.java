package io.casehub.platform.nlp.intent;

import java.util.Objects;

public record ComponentRef(String intentName, int position) {
    public ComponentRef {
        Objects.requireNonNull(intentName, "intentName");
    }
}
