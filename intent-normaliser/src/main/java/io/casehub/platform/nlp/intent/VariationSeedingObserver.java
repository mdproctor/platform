package io.casehub.platform.nlp.intent;

import io.casehub.platform.api.nlp.VariationCorpus;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;

import java.util.logging.Level;
import java.util.logging.Logger;

@ApplicationScoped
public class VariationSeedingObserver {

    private static final Logger LOG = Logger.getLogger(VariationSeedingObserver.class.getName());

    private final VariationCorpus                                                        corpus;
    private final java.util.function.Supplier<java.util.Optional<IntentVariationSeeder>> seederSupplier;

    @Inject
    public VariationSeedingObserver(Instance<VariationCorpus> corpusInstance,
                                    Instance<IntentVariationSeeder> seederInstance) {
        this(corpusInstance.isUnsatisfied() ? null : corpusInstance.get(),
             () -> seederInstance.isResolvable()
                   ? java.util.Optional.of(seederInstance.get())
                   : java.util.Optional.empty());
    }

    /**
     * For tests — supply a seeder directly (or empty for no-op).
     */
    VariationSeedingObserver(VariationCorpus corpus,
                             java.util.function.Supplier<java.util.Optional<IntentVariationSeeder>> seederSupplier) {
        this.corpus         = corpus;
        this.seederSupplier = seederSupplier;
    }

    public void onIntentRegistered(@Observes IntentRegisteredEvent event) {
        var intent = event.intent();
        if (corpus == null) {return;}
        seederSupplier.get().ifPresent(seeder -> {
            if (!corpus.variationsOf(intent.name()).isEmpty()) {return;}
            try {
                var variations = seeder.seed(intent);
                if (!variations.isEmpty()) {
                    corpus.register(intent.name(), variations);
                    LOG.fine(() -> "Seeded " + variations.size() + " variations for intent '"
                                   + intent.name() + "' in namespace '" + intent.namespace() + "'");
                }
            } catch (Exception e) {
                LOG.log(Level.WARNING, "Variation seeding failed for intent '" + intent.name() + "'", e);
            }
        });
    }
}
