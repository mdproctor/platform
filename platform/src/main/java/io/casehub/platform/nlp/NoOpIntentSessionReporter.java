package io.casehub.platform.nlp;

import io.casehub.platform.api.nlp.CompositionMode;
import io.casehub.platform.api.nlp.IntentSessionReporter;
import io.casehub.platform.api.nlp.ResolvedStep;
import io.quarkus.arc.DefaultBean;
import jakarta.enterprise.context.ApplicationScoped;
import java.util.List;

@DefaultBean
@ApplicationScoped
public class NoOpIntentSessionReporter implements IntentSessionReporter {

    @Override
    public void reportSession(String namespace, List<ResolvedStep> steps,
                              CompositionMode mode) {
    }
}
