package io.casehub.platform.nlp.intent;

import io.casehub.platform.api.nlp.AtomicIntent;
import io.casehub.platform.api.nlp.IntentRegistry;
import java.util.Objects;
import java.util.logging.Logger;

public class CompositionStartupRecovery {

    private static final Logger LOG = Logger.getLogger(CompositionStartupRecovery.class.getName());

    private final PromotedIntentSourceRegistry sourceRegistry;
    private final IntentRegistry intentRegistry;

    public CompositionStartupRecovery(PromotedIntentSourceRegistry sourceRegistry,
                                       IntentRegistry intentRegistry) {
        this.sourceRegistry = Objects.requireNonNull(sourceRegistry);
        this.intentRegistry = Objects.requireNonNull(intentRegistry);
    }

    public int recover() {
        var sources = sourceRegistry.allPromotedSources();
        int recovered = 0;
        LOG.info("Recovering " + sources.size() + " promoted intent(s)");
        for (var source : sources) {
            if (intentRegistry.resolve(source.promotedIntentName(), source.namespace()).isEmpty()) {
                var intent = new AtomicIntent(source.promotedIntentName(),
                    source.namespace(), source.parameters());
                intentRegistry.register(intent);
                recovered++;
                LOG.info("Recovered promoted intent: " + source.promotedIntentName()
                    + " in namespace " + source.namespace());
            }
        }
        return recovered;
    }
}
