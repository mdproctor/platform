package io.casehub.template.registry.jpa;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Persistence;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class JpaTemplateStoreTest {

    private static EntityManagerFactory emf;
    private EntityManager em;
    private JpaTemplateStore store;

    @BeforeAll
    static void initEmf() {
        emf = Persistence.createEntityManagerFactory("test-template-registry");
    }

    @AfterAll
    static void closeEmf() {
        if (emf != null) emf.close();
    }

    @BeforeEach
    void setUp() {
        em = emf.createEntityManager();
        store = new JpaTemplateStore(em);
        em.getTransaction().begin();
        em.createQuery("DELETE FROM LearnedTemplateEntity").executeUpdate();
        em.getTransaction().commit();
        em.getTransaction().begin();
    }

    @AfterEach
    void tearDown() {
        if (em.getTransaction().isActive()) em.getTransaction().rollback();
        em.close();
    }

    @Test
    void save_andLoadAll_roundTrips() {
        store.save("ns1", "book-flight", "please {action} a {dest}",
                Map.of("action", "VERB", "dest", "LOCATION"));
        em.getTransaction().commit();
        em.getTransaction().begin();

        var loaded = store.loadAll("ns1");
        assertThat(loaded).hasSize(1);
        assertThat(loaded.get(0).namespace()).isEqualTo("ns1");
        assertThat(loaded.get(0).canonical()).isEqualTo("book-flight");
        assertThat(loaded.get(0).templatePattern()).isEqualTo("please {action} a {dest}");
        assertThat(loaded.get(0).fieldTypes()).containsEntry("action", "VERB")
                                               .containsEntry("dest", "LOCATION");
        assertThat(loaded.get(0).learnedAt()).isNotNull();
    }

    @Test
    void save_duplicateIsIdempotent() {
        store.save("ns1", "book-flight", "please {action} a {dest}",
                Map.of("action", "VERB"));
        store.save("ns1", "book-flight", "please {action} a {dest}",
                Map.of("action", "VERB"));
        em.getTransaction().commit();
        em.getTransaction().begin();

        assertThat(store.loadAll("ns1")).hasSize(1);
    }

    @Test
    void loadAll_returnsEmptyForUnknownNamespace() {
        assertThat(store.loadAll("unknown")).isEmpty();
    }

    @Test
    void delete_removesSingleTemplate() {
        store.save("ns1", "book-flight", "please {action} a {dest}",
                Map.of("action", "VERB"));
        store.save("ns1", "book-flight", "can you {action} to {dest}",
                Map.of("action", "VERB"));
        em.getTransaction().commit();
        em.getTransaction().begin();

        store.delete("ns1", "book-flight", "please {action} a {dest}");
        em.getTransaction().commit();
        em.getTransaction().begin();

        var loaded = store.loadAll("ns1");
        assertThat(loaded).hasSize(1);
        assertThat(loaded.get(0).templatePattern()).isEqualTo("can you {action} to {dest}");
    }

    @Test
    void deleteAll_removesAllForNamespace() {
        store.save("ns1", "book-flight", "please {action}",
                Map.of("action", "VERB"));
        store.save("ns1", "check-status", "show {item}",
                Map.of("item", "NOUN"));
        store.save("ns2", "send-email", "email {who}",
                Map.of("who", "NAME"));
        em.getTransaction().commit();
        em.getTransaction().begin();

        store.deleteAll("ns1");
        em.getTransaction().commit();
        em.getTransaction().begin();

        assertThat(store.loadAll("ns1")).isEmpty();
        assertThat(store.loadAll("ns2")).hasSize(1);
    }

    @Test
    void fieldTypes_preservedAcrossRoundTrip() {
        var fieldTypes = Map.of("action", "VERB", "destination", "LOCATION",
                "date", "DATE", "class", "ENUM");
        store.save("ns1", "book-flight", "{action} to {destination} on {date} in {class}",
                fieldTypes);
        em.getTransaction().commit();
        em.getTransaction().begin();

        var loaded = store.loadAll("ns1");
        assertThat(loaded.get(0).fieldTypes()).isEqualTo(fieldTypes);
    }
}
