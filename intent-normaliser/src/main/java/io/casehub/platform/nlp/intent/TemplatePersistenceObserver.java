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

    private final TemplateStore templateStore;
    private final VariationCorpusRegistry corpusRegistry;

    @Inject
    public TemplatePersistenceObserver(Instance<TemplateStore> templateStoreInstance,
                                       VariationCorpusRegistry corpusRegistry) {
        this.templateStore = templateStoreInstance.isResolvable() ? templateStoreInstance.get() : TemplateStore.noOp();
        this.corpusRegistry = corpusRegistry;
    }

    TemplatePersistenceObserver(TemplateStore templateStore, VariationCorpusRegistry corpusRegistry) {
        this.templateStore = templateStore;
        this.corpusRegistry = corpusRegistry;
    }

    public void onTemplateRegistered(@ObservesAsync VariationTemplateRegisteredEvent event) {
        try {
            templateStore.save(event.namespace(), event.intentName(),
                    event.templatePattern(), event.fieldTypes());
        } catch (Exception e) {
            LOG.log(Level.WARNING, "Failed to persist learned template for '"
                    + event.intentName() + "' in namespace '" + event.namespace() + "'", e);
        }
    }

    public void loadPersistedTemplates(String namespace) {
        try {
            var templates = templateStore.loadAll(namespace);
            if (templates.isEmpty()) {return;}
            corpusRegistry.resolve(namespace).ifPresent(corpus -> {
                for (var t : templates) {
                    corpus.registerTemplate(t.canonical(), t.pattern(), t.fieldTypes());
                }
                LOG.fine(() -> "Loaded " + templates.size() + " persisted templates for namespace '" + namespace + "'");
            });
        } catch (Exception e) {
            LOG.log(Level.WARNING, "Failed to load persisted templates for namespace '" + namespace + "'", e);
        }
    }
}
