package io.casehub.platform.nlp.intent;

import io.casehub.platform.api.nlp.VariationCorpusRegistry;
import io.casehub.template.registry.VariationLiteralRegisteredEvent;
import io.casehub.template.registry.VariationStore;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.ObservesAsync;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;

import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;

@ApplicationScoped
public class VariationPersistenceObserver {

    private static final Logger LOG = Logger.getLogger(VariationPersistenceObserver.class.getName());

    private final Instance<VariationStore> variationStoreInstance;
    private final VariationCorpusRegistry corpusRegistry;

    @Inject
    public VariationPersistenceObserver(Instance<VariationStore> variationStoreInstance,
                                        VariationCorpusRegistry corpusRegistry) {
        this.variationStoreInstance = variationStoreInstance;
        this.corpusRegistry = corpusRegistry;
    }

    public void onVariationRegistered(@ObservesAsync VariationLiteralRegisteredEvent event) {
        if (variationStoreInstance.isUnsatisfied()) return;
        try {
            variationStoreInstance.get().save(
                    event.namespace(), event.intentName(), event.pattern());
        } catch (Exception e) {
            LOG.log(Level.WARNING, "Failed to persist learned variation for "
                    + event.namespace() + ":" + event.intentName(), e);
        }
    }

    public void onStartup(@jakarta.enterprise.event.Observes io.quarkus.runtime.StartupEvent event) {
        if (variationStoreInstance.isUnsatisfied()) return;
        for (String namespace : corpusRegistry.discover().keySet()) {
            loadPersistedVariations(namespace);
        }
    }

    public void loadPersistedVariations(String namespace) {
        if (variationStoreInstance.isUnsatisfied()) return;
        try {
            var variations = variationStoreInstance.get().loadAll(namespace);
            if (variations.isEmpty()) return;
            corpusRegistry.resolve(namespace).ifPresent(corpus -> {
                for (var v : variations) {
                    corpus.register(v.templateName(), Set.of(v.pattern()));
                }
                LOG.fine(() -> "Loaded " + variations.size() + " persisted variations for namespace '" + namespace + "'");
            });
        } catch (Exception e) {
            LOG.log(Level.WARNING, "Failed to load persisted variations for namespace '" + namespace + "'", e);
        }
    }
}
