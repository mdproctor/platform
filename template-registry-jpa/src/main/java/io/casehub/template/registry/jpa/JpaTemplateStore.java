package io.casehub.template.registry.jpa;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public class JpaTemplateStore implements io.casehub.template.registry.TemplateStore {

    private static final ObjectMapper                       MAPPER   = new ObjectMapper();
    private static final TypeReference<Map<String, String>> MAP_TYPE = new TypeReference<>() {};

    private final EntityManager em;

    public JpaTemplateStore(EntityManager em) {
        this.em = Objects.requireNonNull(em, "em");
    }

    @Override
    public void save(String namespace, String canonical, String templatePattern,
                     Map<String, String> fieldTypes) {
        boolean exists = em.createQuery(
                                   "SELECT COUNT(e) FROM LearnedTemplateEntity e " +
                                   "WHERE e.namespace = :ns AND e.canonical = :c AND e.templatePattern = :tp",
                                   Long.class)
                           .setParameter("ns", namespace)
                           .setParameter("c", canonical)
                           .setParameter("tp", templatePattern)
                           .getSingleResult() > 0;
        if (!exists) {
            var entity = new LearnedTemplateEntity();
            entity.namespace       = namespace;
            entity.canonical       = canonical;
            entity.templatePattern = templatePattern;
            entity.fieldTypes      = serialiseFieldTypes(fieldTypes);
            entity.learnedAt       = Instant.now();
            em.persist(entity);
        }
    }

    @Override
    public List<io.casehub.template.registry.TemplateStore.LearnedTemplate> loadAll(String namespace) {
        return em.createQuery(
                         "SELECT e FROM LearnedTemplateEntity e WHERE e.namespace = :ns",
                         LearnedTemplateEntity.class)
                 .setParameter("ns", namespace)
                 .getResultList()
                 .stream()
                 .map(e -> new io.casehub.template.registry.TemplateStore.LearnedTemplate(e.namespace, e.canonical,
                                                                                          e.templatePattern, deserialiseFieldTypes(e.fieldTypes), e.learnedAt))
                 .toList();
    }

    @Override
    public void delete(String namespace, String canonical, String templatePattern) {
        em.createQuery(
                  "DELETE FROM LearnedTemplateEntity e " +
                  "WHERE e.namespace = :ns AND e.canonical = :c AND e.templatePattern = :tp")
          .setParameter("ns", namespace)
          .setParameter("c", canonical)
          .setParameter("tp", templatePattern)
          .executeUpdate();
    }

    @Override
    public void deleteAll(String namespace) {
        em.createQuery("DELETE FROM LearnedTemplateEntity e WHERE e.namespace = :ns")
          .setParameter("ns", namespace)
          .executeUpdate();
    }

    private static String serialiseFieldTypes(Map<String, String> fieldTypes) {
        try {
            return MAPPER.writeValueAsString(fieldTypes);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Cannot serialise field types", e);
        }
    }

    private static Map<String, String> deserialiseFieldTypes(String json) {
        try {
            return MAPPER.readValue(json, MAP_TYPE);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot deserialise field types: " + json, e);
        }
    }
}
