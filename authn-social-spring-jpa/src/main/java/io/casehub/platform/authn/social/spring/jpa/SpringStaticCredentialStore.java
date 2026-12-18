package io.casehub.platform.authn.social.spring.jpa;

import io.casehub.platform.api.authn.CredentialState;
import io.casehub.platform.api.authn.CredentialType;
import io.casehub.platform.api.authn.StaticCredentialRecord;
import io.casehub.platform.api.authn.StaticCredentialStore;
import io.casehub.platform.api.util.UUIDv7;
import io.casehub.platform.authn.social.jpa.CredentialHasher;
import io.casehub.platform.authn.social.jpa.StaticCredentialEntity;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

public class SpringStaticCredentialStore implements StaticCredentialStore {

    private final StaticCredentialRepository repo;
    private final Duration gracePeriodTtl;

    public SpringStaticCredentialStore(StaticCredentialRepository repo, Duration gracePeriodTtl) {
        this.repo = repo;
        this.gracePeriodTtl = gracePeriodTtl;
    }

    @Override
    @Transactional
    public void store(StaticCredentialRecord record) {
        repo.findByActorIdAndProviderAndTenancyIdAndNameAndStatus(
                    record.actorId(), record.provider(), record.tenancyId(),
                    record.name(), CredentialState.ACTIVE)
            .ifPresent(repo::delete);
        if (record.isDefault()) {
            repo.clearDefaultByActorIdAndProviderAndTenancyId(
                    record.actorId(), record.provider(), record.tenancyId(), Instant.now());
        }
        repo.save(StaticCredentialEntity.fromRecord(record));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<StaticCredentialRecord> find(String actorId, String provider, String tenancyId) {
        return repo.findByActorIdAndProviderAndTenancyIdAndStatusAndIsDefault(
                           actorId, provider, tenancyId, CredentialState.ACTIVE, true)
                   .map(StaticCredentialEntity::toRecord);
    }

    @Override
    @Transactional(readOnly = true)
    public List<StaticCredentialRecord> findAll(String actorId, String tenancyId) {
        return repo.findByActorIdAndTenancyIdAndStatus(actorId, tenancyId, CredentialState.ACTIVE)
                .stream()
                .map(StaticCredentialEntity::toRecord)
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<StaticCredentialRecord> findByName(String actorId, String provider,
                                                       String tenancyId, String name) {
        return repo.findByActorIdAndProviderAndTenancyIdAndNameAndStatus(
                           actorId, provider, tenancyId, name, CredentialState.ACTIVE)
                   .map(StaticCredentialEntity::toRecord);
    }

    @Override
    @Transactional(readOnly = true)
    public List<StaticCredentialRecord> findAllForProvider(String actorId, String provider,
                                                           String tenancyId) {
        return repo.findAllByActorIdAndProviderAndTenancyIdAndStatus(
                           actorId, provider, tenancyId, CredentialState.ACTIVE)
                   .stream()
                   .map(StaticCredentialEntity::toRecord)
                   .toList();
    }

    @Override
    @Transactional
    public void deleteByName(String actorId, String provider, String tenancyId, String name) {
        var entity = repo.findByActorIdAndProviderAndTenancyIdAndNameAndStatus(
                actorId, provider, tenancyId, name, CredentialState.ACTIVE);
        boolean wasDefault = entity.map(e -> e.isDefault).orElse(false);

        repo.deleteByActorIdAndProviderAndTenancyIdAndName(actorId, provider, tenancyId, name);

        if (wasDefault) {
            repo.findFirstByActorIdAndProviderAndTenancyIdAndStatusOrderByCreatedAtAsc(
                        actorId, provider, tenancyId, CredentialState.ACTIVE)
                .ifPresent(e -> {
                    e.isDefault = true;
                    e.updatedAt = Instant.now();
                    repo.save(e);
                });
        }
    }

    @Override
    @Transactional
    public void setDefault(String actorId, String provider, String tenancyId, String name) {
        repo.clearDefaultByActorIdAndProviderAndTenancyId(actorId, provider, tenancyId, Instant.now());
        repo.setDefaultByActorIdAndProviderAndTenancyIdAndName(
                actorId, provider, tenancyId, name, CredentialState.ACTIVE, Instant.now());
    }


    @Override
    @Transactional
    public void delete(String actorId, String provider, String tenancyId) {
        repo.deleteByActorIdAndProviderAndTenancyId(actorId, provider, tenancyId);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<StaticCredentialRecord> lookup(String credential) {
        String hash = CredentialHasher.sha256Hex(credential);
        return repo.findByCredentialHashAndStatusInAndNotExpired(
                hash,
                List.of(CredentialState.ACTIVE, CredentialState.GRACE_PERIOD),
                Instant.now())
                .map(StaticCredentialEntity::toRecord);
    }

    @Override
    @Transactional
    public StaticCredentialRecord rotate(String actorId, String provider,
                                         String tenancyId, String newCredential) {
        var now = Instant.now();
        var existing = repo.findByActorIdAndProviderAndTenancyIdAndStatusNot(
                actorId, provider, tenancyId, CredentialState.REVOKED);

        CredentialType activeType = CredentialType.API_KEY;
        String         activeName = "default";
        for (var entity : existing) {
            if (entity.status == CredentialState.GRACE_PERIOD) {
                entity.status    = CredentialState.REVOKED;
                entity.updatedAt = now;
                repo.save(entity);
            } else if (entity.status == CredentialState.ACTIVE) {
                activeType       = entity.type;
                activeName       = entity.name;
                entity.status    = CredentialState.GRACE_PERIOD;
                entity.expiresAt = now.plus(gracePeriodTtl);
                entity.updatedAt = now;
                entity.isDefault = false;
                repo.save(entity);
            }
        }

        var newEntity = new StaticCredentialEntity();
        newEntity.id             = UUIDv7.generate();
        newEntity.actorId        = actorId;
        newEntity.provider       = provider;
        newEntity.tenancyId      = tenancyId;
        newEntity.credentialHash = CredentialHasher.sha256Hex(newCredential);
        newEntity.type           = activeType;
        newEntity.status         = CredentialState.ACTIVE;
        newEntity.createdAt      = now;
        newEntity.updatedAt      = now;
        newEntity.name           = activeName;
        newEntity.isDefault      = true;
        repo.save(newEntity);

        return new StaticCredentialRecord(actorId, tenancyId, provider,
                                          newCredential, activeType, now, now,
                                          CredentialState.ACTIVE, null, activeName, true);
    }

    @Override
    @Transactional
    public StaticCredentialRecord rotateByName(String actorId, String provider,
                                               String tenancyId, String name, String newCredential) {
        var now = Instant.now();
        var existing = repo.findByActorIdAndProviderAndTenancyIdAndNameAndStatusNot(
                actorId, provider, tenancyId, name, CredentialState.REVOKED);

        CredentialType activeType = CredentialType.API_KEY;
        boolean        wasDefault = false;
        for (var entity : existing) {
            if (entity.status == CredentialState.GRACE_PERIOD) {
                entity.status    = CredentialState.REVOKED;
                entity.updatedAt = now;
                repo.save(entity);
            } else if (entity.status == CredentialState.ACTIVE) {
                activeType       = entity.type;
                wasDefault       = entity.isDefault;
                entity.status    = CredentialState.GRACE_PERIOD;
                entity.expiresAt = now.plus(gracePeriodTtl);
                entity.updatedAt = now;
                entity.isDefault = false;
                repo.save(entity);
            }
        }

        var newEntity = new StaticCredentialEntity();
        newEntity.id             = UUIDv7.generate();
        newEntity.actorId        = actorId;
        newEntity.provider       = provider;
        newEntity.tenancyId      = tenancyId;
        newEntity.credentialHash = CredentialHasher.sha256Hex(newCredential);
        newEntity.type           = activeType;
        newEntity.status         = CredentialState.ACTIVE;
        newEntity.createdAt      = now;
        newEntity.updatedAt      = now;
        newEntity.name           = name;
        newEntity.isDefault      = wasDefault;
        repo.save(newEntity);

        return new StaticCredentialRecord(actorId, tenancyId, provider,
                                          newCredential, activeType, now, now,
                                          CredentialState.ACTIVE, null, name, wasDefault);
    }

    @Override
    @Transactional
    public void revokeByName(String actorId, String provider, String tenancyId, String name) {
        var entity = repo.findByActorIdAndProviderAndTenancyIdAndNameAndStatus(
                actorId, provider, tenancyId, name, CredentialState.ACTIVE);
        boolean wasDefault = entity.map(e -> e.isDefault).orElse(false);

        repo.revokeByActorIdAndProviderAndTenancyIdAndName(
                actorId, provider, tenancyId, name,
                CredentialState.REVOKED, Instant.now());

        if (wasDefault) {
            repo.findFirstByActorIdAndProviderAndTenancyIdAndStatusOrderByCreatedAtAsc(
                        actorId, provider, tenancyId, CredentialState.ACTIVE)
                .ifPresent(e -> {
                    e.isDefault = true;
                    e.updatedAt = Instant.now();
                    repo.save(e);
                });
        }
    }


    @Override
    @Transactional
    public void revoke(String actorId, String provider, String tenancyId) {
        repo.revokeByActorIdAndProviderAndTenancyId(
                actorId, provider, tenancyId,
                CredentialState.REVOKED, Instant.now());
    }
}
