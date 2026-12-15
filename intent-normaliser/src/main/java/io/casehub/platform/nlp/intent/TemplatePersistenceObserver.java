package io.casehub.platform.nlp.intent;

import io.casehub.platform.api.nlp.VariationCorpusRegistry;
import io.casehub.template.registry.TemplateStore;
import io.casehub.template.registry.VariationTemplateRegisteredEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.ObservesAsync;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;

import java.util.logging.Level;
import java.util.logging.Logger;

@ApplicationScoped
public class TemplatePersistenceObserver {

    private static final Logger LOG = Logger.getLogger(TemplatePersistenceObserver.class.getName());

    private final Instance<TemplateStore> templateStoreInstance;
    private final VariationCorpusRegistry corpusRegistry;

    @Inject
    public TemplatePersistenceObserver(Instance<TemplateStore> templateStoreInstance,
                                       VariationCorpusRegistry corpusRegistry) {
        this.templateStoreInstance = templateStoreInstance;
        this.corpusRegistry = corpusRegistry;
    }

    public void onTemplateRegistered(@ObservesAsync VariationTemplateRegisteredEvent event) {
        if (templateStoreInstance.isUnsatisfied()) return;
        try {
            templateStoreInstance.get().save(
                    event.namespace(), event.intentName(),
                    event.templatePattern(), event.fieldTypes());
        } catch (Exception e) {
            LOG.log(Level.WARNING, "Failed to persist learned template for "
                    + event.namespace() + ":" + event.intentName(), e);
        }
    }

    public void onStartup(@jakarta.enterprise.event.Observes io.quarkus.runtime.StartupEvent event) {
        if (templateStoreInstance.isUnsatisfied()) {return;}
        for (String namespace : corpusRegistry.discover().keySet()) {
            loadPersistedTemplates(namespace);
        }
    }


    public void loadPersistedTemplates(String namespace) {
        if (templateStoreInstance.isUnsatisfied()) return;
        try {
            var templates = templateStoreInstance.get().loadAll(namespace);
            if (templates.isEmpty()) return;
            corpusRegistry.resolve(namespace).ifPresent(corpus -> {
                for (var t : templates) {
                    corpus.registerTemplate(t.canonical(), t.templatePattern(), t.fieldTypes());
                }
                LOG.fine(() -> "Loaded " + templates.size() + " persisted templates for namespace '" + namespace + "'");
            });
        } catch (Exception e) {
            LOG.log(Level.WARNING, "Failed to load persisted templates for namespace '" + namespace + "'", e);
        }
    }
}
