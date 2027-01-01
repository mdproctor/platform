package io.casehub.plugin.catalog.core;

import io.casehub.plugin.manifest.CapabilityPublisher;
import io.casehub.plugin.manifest.CatalogStartupComplete;
import io.casehub.plugin.manifest.Conflict;
import io.casehub.plugin.manifest.PluginCatalog;
import io.casehub.plugin.manifest.PluginCatalogStore;
import io.casehub.plugin.manifest.PluginDeregisteredEvent;
import io.casehub.plugin.manifest.PluginIdentity;
import io.casehub.plugin.manifest.PluginManifest;
import io.casehub.plugin.manifest.PluginRegisteredEvent;
import io.casehub.plugin.manifest.PluginSearchStrategy;
import io.casehub.plugin.manifest.RegistrationPhase;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.inject.Inject;
import org.jboss.logging.Logger;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

@ApplicationScoped
public class DefaultPluginCatalog implements PluginCatalog {

    private static final Logger LOG = Logger.getLogger(DefaultPluginCatalog.class);

    private final ConcurrentHashMap<String, PluginManifest> entries = new ConcurrentHashMap<>();
    private final PluginCatalogStore store;
    private final PluginSearchStrategy searchStrategy;
    private volatile boolean startupComplete;

    private Event<PluginRegisteredEvent> registeredEvent;
    private Event<PluginDeregisteredEvent> deregisteredEvent;
    private Event<CatalogStartupComplete> catalogStartupComplete;
    private java.util.function.Consumer<CatalogStartupComplete> startupCompleteCallback;
    private CatalogValidator catalogValidator;

    @Inject
    public DefaultPluginCatalog(PluginCatalogStore store,
                                PluginSearchStrategy searchStrategy) {
        this.store = store;
        this.searchStrategy = searchStrategy;
    }

    public DefaultPluginCatalog(PluginCatalogStore store) {
        this(store, new NoOpPluginSearchStrategy());
    }

    public DefaultPluginCatalog() {
        this(new NoOpPluginCatalogStore(), new NoOpPluginSearchStrategy());
    }

    @Inject
    void setCdiEvents(Event<PluginRegisteredEvent> registeredEvent,
                      Event<PluginDeregisteredEvent> deregisteredEvent) {
        this.registeredEvent = registeredEvent;
        this.deregisteredEvent = deregisteredEvent;
    }

    @Inject
    void setCatalogValidator(CatalogValidator catalogValidator) {
        this.catalogValidator = catalogValidator;
    }

    @Inject
    void setCatalogStartupCompleteEvent(Event<CatalogStartupComplete> catalogStartupComplete) {
        this.catalogStartupComplete = catalogStartupComplete;
    }

    void setStartupCompleteCallback(java.util.function.Consumer<CatalogStartupComplete> callback) {
        this.startupCompleteCallback = callback;
    }


    @Override
    public void register(PluginManifest manifest) {
        String key = key(manifest.identity());
        entries.put(key, manifest);
        store.save(manifest);

        if (startupComplete && catalogValidator != null) {
            var warnings = catalogValidator.validateSingle(manifest);
            warnings.forEach(w -> LOG.warnf("Late registration warning: %s", w));
        }

        if (registeredEvent != null) {
            var phase = startupComplete ? RegistrationPhase.LATE : RegistrationPhase.STARTUP;
            registeredEvent.fire(new PluginRegisteredEvent(manifest, phase));
        }
    }

    @Override
    public void registerAll(Collection<PluginManifest> manifests) {
        manifests.forEach(this::register);
    }

    @Override
    public void remove(PluginIdentity identity) {
        String key = key(identity);
        PluginManifest removed = entries.remove(key);
        if (removed != null) {
            store.remove(identity);
            if (deregisteredEvent != null) {
                deregisteredEvent.fire(new PluginDeregisteredEvent(identity));
            }
        }
    }

    @Override
    public Optional<PluginManifest> resolve(String name, String version) {
        return Optional.ofNullable(entries.get(name + ":" + version));
    }

    @Override
    public List<PluginManifest> providing(String namespace, String name) {
        return entries.values().stream()
                .filter(m -> m.capabilities().provides().stream()
                        .anyMatch(c -> c.namespace().equals(namespace) && c.name().equals(name)))
                .toList();
    }

    @Override
    public List<PluginManifest> all() {
        return List.copyOf(entries.values());
    }

    @Override
    public List<PluginManifest> search(String query) {
        return searchStrategy.search(query, all());
    }

    @Override
    public List<PluginManifest> dependencyOrder() {
        return DependencyResolver.resolve(entries.values());
    }

    @Override
    public List<Conflict> conflicts() {
        return ConflictDetector.detect(entries.values());
    }


    void onStartup(@jakarta.enterprise.event.Observes @jakarta.annotation.Priority(1) io.quarkus.runtime.StartupEvent event,
                   jakarta.enterprise.inject.Instance<CapabilityPublisher> publishers) {
        publishers.forEach(pub -> registerAll(pub.discover()));
        if (catalogValidator != null) {
            catalogValidator.validateAll("unknown");
        }
        markStartupComplete();
    }

    public void markStartupComplete() {
        this.startupComplete = true;
        var event = new CatalogStartupComplete(entries.size());
        if (catalogStartupComplete != null) {
            catalogStartupComplete.fire(event);
        }
        if (startupCompleteCallback != null) {
            startupCompleteCallback.accept(event);
        }
    }

    private static String key(PluginIdentity id) {
        return id.name() + ":" + id.version();
    }
}
