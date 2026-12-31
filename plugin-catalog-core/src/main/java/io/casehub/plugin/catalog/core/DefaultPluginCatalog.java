package io.casehub.plugin.catalog.core;

import io.casehub.plugin.manifest.*;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.inject.Inject;
import org.jboss.logging.Logger;

import java.util.*;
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
    }

    private static String key(PluginIdentity id) {
        return id.name() + ":" + id.version();
    }
}
