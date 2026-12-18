package io.casehub.platform.authn.social.spring.jpa;

import io.casehub.platform.api.authn.CredentialState;
import io.casehub.platform.api.authn.CredentialType;
import io.casehub.platform.api.util.UUIDv7;
import io.casehub.platform.authn.social.jpa.StaticCredentialEntity;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.AutoConfigurationPackage;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest
@Import(CredentialRetentionSchedulerTest.TestConfig.class)
class CredentialRetentionSchedulerTest {

    @Configuration
    @AutoConfigurationPackage
    @EnableJpaRepositories(basePackageClasses = StaticCredentialRepository.class)
    @EntityScan(basePackageClasses = StaticCredentialEntity.class)
    static class TestConfig {
        @Bean
        CredentialRetentionScheduler credentialRetentionScheduler(StaticCredentialRepository repo) {
            return new CredentialRetentionScheduler(repo, 365, 30);
        }
    }

    @Autowired
    private StaticCredentialRepository repo;

    @Autowired
    private CredentialRetentionScheduler scheduler;

    @BeforeEach
    void cleanTable() {
        repo.deleteAll();
        repo.flush();
    }

    @Test
    void purgeRevokedCredentials_removesOldRevoked_retainsRecent() {
        var old = createEntity(CredentialState.REVOKED,
                Instant.now().minus(Duration.ofDays(400)), null);
        var recent = createEntity(CredentialState.REVOKED,
                Instant.now().minus(Duration.ofDays(100)), null);
        var active = createEntity(CredentialState.ACTIVE,
                Instant.now().minus(Duration.ofDays(400)), null);
        repo.saveAll(java.util.List.of(old, recent, active));
        repo.flush();

        scheduler.purgeRevokedCredentials();

        assertThat(repo.findById(old.id)).isEmpty();
        assertThat(repo.findById(recent.id)).isPresent();
        assertThat(repo.findById(active.id)).isPresent();
    }

    @Test
    void purgeExpiredGracePeriod_removesExpired_retainsRecent() {
        var expired = createEntity(CredentialState.GRACE_PERIOD,
                Instant.now().minus(Duration.ofDays(60)),
                Instant.now().minus(Duration.ofDays(45)));
        var recentGrace = createEntity(CredentialState.GRACE_PERIOD,
                Instant.now().minus(Duration.ofDays(10)),
                Instant.now().minus(Duration.ofDays(5)));
        var noExpiry = createEntity(CredentialState.GRACE_PERIOD,
                Instant.now().minus(Duration.ofDays(60)), null);
        repo.saveAll(java.util.List.of(expired, recentGrace, noExpiry));
        repo.flush();

        scheduler.purgeExpiredGracePeriodCredentials();

        assertThat(repo.findById(expired.id)).isEmpty();
        assertThat(repo.findById(recentGrace.id)).isPresent();
        assertThat(repo.findById(noExpiry.id)).isPresent();
    }

    @Test
    void purgeRevokedCredentials_multipleCredentialsSameProvider_onlyRemovesRevokedPastRetention() {
        var active1 = createEntity(CredentialState.ACTIVE, Instant.now(), null, "work", true);
        var active2 = createEntity(CredentialState.ACTIVE, Instant.now(), null, "personal", false);
        var oldRevoked = createEntity(CredentialState.REVOKED,
                                      Instant.now().minus(Duration.ofDays(400)), null, "old-key", false);
        repo.saveAll(java.util.List.of(active1, active2, oldRevoked));
        repo.flush();

        scheduler.purgeRevokedCredentials();

        assertThat(repo.findById(active1.id)).isPresent();
        assertThat(repo.findById(active2.id)).isPresent();
        assertThat(repo.findById(oldRevoked.id)).isEmpty();
    }

    @Test
    void purgeExpiredGracePeriod_multipleCredentialsSameProvider_onlyRemovesExpired() {
        var active1 = createEntity(CredentialState.ACTIVE, Instant.now(), null, "work", true);
        var expiredGrace = createEntity(CredentialState.GRACE_PERIOD,
                                        Instant.now().minus(Duration.ofDays(60)),
                                        Instant.now().minus(Duration.ofDays(45)), "rotated-key", false);
        var active2 = createEntity(CredentialState.ACTIVE, Instant.now(), null, "personal", false);
        repo.saveAll(java.util.List.of(active1, expiredGrace, active2));
        repo.flush();

        scheduler.purgeExpiredGracePeriodCredentials();

        assertThat(repo.findById(active1.id)).isPresent();
        assertThat(repo.findById(active2.id)).isPresent();
        assertThat(repo.findById(expiredGrace.id)).isEmpty();
    }


    private static StaticCredentialEntity createEntity(CredentialState status,
                                                        Instant updatedAt,
                                                        Instant expiresAt) {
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
        return entity;
    }

    private static StaticCredentialEntity createEntity(CredentialState status,
                                                       Instant updatedAt,
                                                       Instant expiresAt,
                                                       String name,
                                                       boolean isDefault) {
        var entity = createEntity(status, updatedAt, expiresAt);
        entity.name      = name;
        entity.isDefault = isDefault;
        return entity;
    }

}
