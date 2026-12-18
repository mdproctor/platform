package io.casehub.platform.authn.social.jpa;

import io.casehub.platform.api.authn.CredentialState;
import io.casehub.platform.api.authn.CredentialType;
import io.casehub.platform.api.util.UUIDv7;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Persistence;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class CredentialRetentionPurgeTest {

    private static EntityManagerFactory emf;
    private EntityManager em;
    private CredentialRetentionPurge purge;

    @BeforeAll
    static void createFactory() {
        emf = Persistence.createEntityManagerFactory("test-unit", Map.of(
                "jakarta.persistence.jdbc.url", "jdbc:h2:mem:cred_retention_test;DB_CLOSE_DELAY=-1",
                "jakarta.persistence.jdbc.driver", "org.h2.Driver",
                "hibernate.hbm2ddl.auto", "create-drop",
                "hibernate.show_sql", "false"
        ));
    }

    @AfterAll
    static void closeFactory() {
        if (emf != null) emf.close();
    }

    @BeforeEach
    void setUp() {
        em = emf.createEntityManager();
        em.getTransaction().begin();
        purge = createPurge(365, 30);
    }

    @AfterEach
    void cleanUp() {
        if (em != null) {
            if (em.getTransaction().isActive()) em.getTransaction().rollback();
            em.close();
        }
    }

    @Test
    void purgeRevokedCredentials_removesOldRevoked_retainsRecent() {
        insertEntity(CredentialState.REVOKED, Instant.now().minus(Duration.ofDays(400)), null);
        insertEntity(CredentialState.REVOKED, Instant.now().minus(Duration.ofDays(100)), null);
        insertEntity(CredentialState.ACTIVE, Instant.now().minus(Duration.ofDays(400)), null);

        purge.purgeRevokedCredentials();

        assertEquals(2, countAll());
    }

    @Test
    void purgeRevokedCredentials_noRevoked_deletesNothing() {
        insertEntity(CredentialState.ACTIVE, Instant.now(), null);

        purge.purgeRevokedCredentials();

        assertEquals(1, countAll());
    }

    @Test
    void purgeExpiredGracePeriodCredentials_removesExpired_retainsRecent() {
        insertEntity(CredentialState.GRACE_PERIOD,
                Instant.now().minus(Duration.ofDays(60)),
                Instant.now().minus(Duration.ofDays(45)));
        insertEntity(CredentialState.GRACE_PERIOD,
                Instant.now().minus(Duration.ofDays(10)),
                Instant.now().minus(Duration.ofDays(5)));
        insertEntity(CredentialState.GRACE_PERIOD,
                Instant.now().minus(Duration.ofDays(60)), null);

        purge.purgeExpiredGracePeriodCredentials();

        assertEquals(2, countAll());
    }

    @Test
    void purgeExpiredGracePeriodCredentials_noExpired_deletesNothing() {
        insertEntity(CredentialState.GRACE_PERIOD,
                Instant.now(), Instant.now().plus(Duration.ofHours(24)));

        purge.purgeExpiredGracePeriodCredentials();

        assertEquals(1, countAll());
    }

    @Test
    void purgeRevokedCredentials_respectsRetentionDays() {
        purge = createPurge(10, 30);
        insertEntity(CredentialState.REVOKED, Instant.now().minus(Duration.ofDays(15)), null);
        insertEntity(CredentialState.REVOKED, Instant.now().minus(Duration.ofDays(5)), null);

        purge.purgeRevokedCredentials();

        assertEquals(1, countAll());
    }

    @Test
    void purgeExpiredGracePeriodCredentials_respectsRetentionDays() {
        purge = createPurge(365, 5);
        insertEntity(CredentialState.GRACE_PERIOD,
                Instant.now().minus(Duration.ofDays(20)),
                Instant.now().minus(Duration.ofDays(10)));
        insertEntity(CredentialState.GRACE_PERIOD,
                Instant.now().minus(Duration.ofDays(3)),
                Instant.now().minus(Duration.ofDays(2)));

        purge.purgeExpiredGracePeriodCredentials();

        assertEquals(1, countAll());
    }

    @Test
    void purgeRevokedCredentials_multipleCredentialsSameProvider_onlyRemovesRevokedPastRetention() {
        insertEntity(CredentialState.ACTIVE, Instant.now(), null, "work", true);
        insertEntity(CredentialState.ACTIVE, Instant.now(), null, "personal", false);
        insertEntity(CredentialState.REVOKED, Instant.now().minus(Duration.ofDays(400)), null, "old-key", false);

        purge.purgeRevokedCredentials();

        assertEquals(2, countAll());
        assertEquals(2, countByStatus(CredentialState.ACTIVE));
    }

    @Test
    void purgeExpiredGracePeriodCredentials_multipleCredentialsSameProvider_onlyRemovesExpired() {
        insertEntity(CredentialState.ACTIVE, Instant.now(), null, "work", true);
        insertEntity(CredentialState.GRACE_PERIOD,
                     Instant.now().minus(Duration.ofDays(60)),
                     Instant.now().minus(Duration.ofDays(45)), "rotated-key", false);
        insertEntity(CredentialState.ACTIVE, Instant.now(), null, "personal", false);

        purge.purgeExpiredGracePeriodCredentials();

        assertEquals(2, countAll());
        assertEquals(2, countByStatus(CredentialState.ACTIVE));
    }

    @Test
    void purgeRevokedCredentials_multipleRevokedSameProvider_removesOnlyPastRetention() {
        insertEntity(CredentialState.REVOKED, Instant.now().minus(Duration.ofDays(400)), null, "very-old", false);
        insertEntity(CredentialState.REVOKED, Instant.now().minus(Duration.ofDays(100)), null, "recent-revoked", false);
        insertEntity(CredentialState.ACTIVE, Instant.now(), null, "current", true);

        purge.purgeRevokedCredentials();

        assertEquals(2, countAll());
        assertEquals(1, countByStatus(CredentialState.ACTIVE));
        assertEquals(1, countByStatus(CredentialState.REVOKED));
    }


    private CredentialRetentionPurge createPurge(int revokedDays, int expiredGraceDays) {
        var p = new CredentialRetentionPurge();
        try {
            var emField = CredentialRetentionPurge.class.getDeclaredField("entityManager");
            emField.setAccessible(true);
            emField.set(p, em);
            var revokedField = CredentialRetentionPurge.class.getDeclaredField("revokedRetentionDays");
            revokedField.setAccessible(true);
            revokedField.set(p, revokedDays);
            var graceField = CredentialRetentionPurge.class.getDeclaredField("expiredGraceRetentionDays");
            graceField.setAccessible(true);
            graceField.set(p, expiredGraceDays);
        } catch (ReflectiveOperationException e) {
            throw new RuntimeException(e);
        }
        return p;
    }

    private void insertEntity(CredentialState status, Instant updatedAt, Instant expiresAt) {
        var entity = new StaticCredentialEntity();
        entity.id = UUIDv7.generate();
        entity.actorId = "actor-1";
        entity.provider = "test";
        entity.tenancyId = "tenant-1";
        entity.credentialHash = UUIDv7.generate();
        entity.type = CredentialType.API_KEY;
        entity.status = status;
        entity.createdAt = updatedAt;
        entity.updatedAt = updatedAt;
        entity.expiresAt = expiresAt;
        em.persist(entity);
        em.flush();
    }

    private void insertEntity(CredentialState status, Instant updatedAt, Instant expiresAt,
                              String name, boolean isDefault) {
        var entity = new StaticCredentialEntity();
        entity.id             = UUIDv7.generate();
        entity.actorId        = "actor-1";
        entity.provider       = "test";
        entity.tenancyId      = "tenant-1";
        entity.credentialHash = UUIDv7.generate();
        entity.type           = CredentialType.API_KEY;
        entity.status         = status;
        entity.createdAt      = updatedAt;
        entity.updatedAt      = updatedAt;
        entity.expiresAt      = expiresAt;
        entity.name           = name;
        entity.isDefault      = isDefault;
        em.persist(entity);
        em.flush();
    }

    private long countByStatus(CredentialState status) {
        return em.createQuery("SELECT COUNT(e) FROM StaticCredentialEntity e WHERE e.status = :status", Long.class)
                 .setParameter("status", status)
                 .getSingleResult();
    }


    private long countAll() {
        return em.createQuery("SELECT COUNT(e) FROM StaticCredentialEntity e", Long.class).getSingleResult();
    }
}
