package io.casehub.plugin.catalog.jpa;

import io.casehub.plugin.manifest.PlaybookStore;
import io.casehub.plugin.manifest.PluginIdentity;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Alternative;
import jakarta.annotation.Priority;
import jakarta.persistence.EntityManager;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;

import java.util.List;
import java.util.Optional;

@ApplicationScoped
@Alternative
@Priority(2)
public class JpaPlaybookStore implements PlaybookStore {

    @Inject
    EntityManager em;

    @Override
    @Transactional
    public void store(PluginIdentity identity, String content) {
        var id = new PlaybookContentId(identity.name(), identity.version());
        PlaybookContentEntity existing = em.find(PlaybookContentEntity.class, id);
        if (existing != null) {
            existing.setContent(content);
        } else {
            em.persist(new PlaybookContentEntity(identity.name(), identity.version(), content));
        }
    }

    @Override
    public Optional<String> load(PluginIdentity identity) {
        var id = new PlaybookContentId(identity.name(), identity.version());
        PlaybookContentEntity entity = em.find(PlaybookContentEntity.class, id);
        return entity != null ? Optional.of(entity.getContent()) : Optional.empty();
    }

    @Override
    @Transactional
    public void remove(PluginIdentity identity) {
        var id = new PlaybookContentId(identity.name(), identity.version());
        PlaybookContentEntity entity = em.find(PlaybookContentEntity.class, id);
        if (entity != null) em.remove(entity);
    }

    @Override
    public List<PluginIdentity> list() {
        return em.createQuery(
                        "SELECT e FROM PlaybookContentEntity e", PlaybookContentEntity.class)
                .getResultList().stream()
                .map(e -> new PluginIdentity(e.getName(), e.getVersion(), null))
                .toList();
    }
}
