package io.casehub.template.registry.jpa;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.casehub.template.registry.TemplateStore;
import jakarta.persistence.EntityManager;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public class JpaTemplateStore implements TemplateStore {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final TypeReference<Map<String, String>> MAP_TYPE = new TypeReference<>() {};

    private final EntityManager em;

    public JpaTemplateStore(EntityManager em) {
        this.em = Objects.requireNonNull(em, "em");
    }

    @Override
    public void save(String namespace, String canonical, String pattern, Map<String, String> fieldTypes) {
        boolean exists = em.createQuery(
                        "SELECT COUNT(e) FROM LearnedTemplateEntity e " +
                        "WHERE e.namespace = :ns AND e.canonical = :c AND e.pattern = :p",
                        Long.class)
                .setParameter("ns", namespace)
                .setParameter("c", canonical)
                .setParameter("p", pattern)
                .getSingleResult() > 0;
        if (!exists) {
            var entity = new LearnedTemplateEntity();
            entity.namespace = namespace;
            entity.canonical = canonical;
            entity.pattern = pattern;
            entity.fieldTypesJson = toJson(fieldTypes);
            entity.learnedAt = Instant.now();
            em.persist(entity);
        }
    }

    @Override
    public List<LearnedTemplate> loadAll(String namespace) {
        return em.createQuery(
                        "SELECT e FROM LearnedTemplateEntity e WHERE e.namespace = :ns",
                        LearnedTemplateEntity.class)
                .setParameter("ns", namespace)
                .getResultList()
                .stream()
                .map(e -> new LearnedTemplate(e.namespace, e.canonical,
                        e.pattern, fromJson(e.fieldTypesJson), e.learnedAt))
                .toList();
    }

    @Override
    public void delete(String namespace, String canonical, String pattern) {
        em.createQuery(
                        "DELETE FROM LearnedTemplateEntity e " +
                        "WHERE e.namespace = :ns AND e.canonical = :c AND e.pattern = :p")
                .setParameter("ns", namespace)
                .setParameter("c", canonical)
                .setParameter("p", pattern)
                .executeUpdate();
    }

    @Override
    public void deleteAll(String namespace) {
        em.createQuery("DELETE FROM LearnedTemplateEntity e WHERE e.namespace = :ns")
                .setParameter("ns", namespace)
                .executeUpdate();
    }

    private static String toJson(Map<String, String> fieldTypes) {
        try {
            return MAPPER.writeValueAsString(fieldTypes != null ? fieldTypes : Map.of());
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Failed to serialize field types", e);
        }
    }

    private static Map<String, String> fromJson(String json) {
        if (json == null || json.isBlank()) {return Map.of();}
        try {
            return MAPPER.readValue(json, MAP_TYPE);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to deserialize field types: " + json, e);
        }
    }
}
