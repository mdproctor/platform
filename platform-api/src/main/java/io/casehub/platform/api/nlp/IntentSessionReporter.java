package io.casehub.platform.api.nlp;

import java.util.List;

public interface IntentSessionReporter {
    void reportSession(String namespace, List<ResolvedStep> steps, CompositionMode mode);
}
