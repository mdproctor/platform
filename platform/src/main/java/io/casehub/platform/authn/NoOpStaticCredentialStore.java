package io.casehub.platform.authn;

import io.casehub.platform.api.authn.StaticCredentialRecord;
import io.casehub.platform.api.authn.StaticCredentialStore;
import io.quarkus.arc.DefaultBean;
import jakarta.enterprise.context.ApplicationScoped;

import java.util.List;
import java.util.Optional;

@DefaultBean
@ApplicationScoped
public class NoOpStaticCredentialStore implements StaticCredentialStore {

    @Override
    public void store(StaticCredentialRecord record) {}

    @Override
    public Optional<StaticCredentialRecord> find(String actorId, String provider, String tenancyId) {
        return Optional.empty();
    }

    @Override
    public List<StaticCredentialRecord> findAll(String actorId, String tenancyId) {
        return List.of();
    }

    @Override
    public void delete(String actorId, String provider, String tenancyId) {}

    @Override
    public void revoke(String actorId, String provider, String tenancyId) {}

    @Override
    public Optional<StaticCredentialRecord> findByName(String actorId, String provider,
                                                       String tenancyId, String name) {
        return Optional.empty();
    }

    @Override
    public List<StaticCredentialRecord> findAllForProvider(String actorId, String provider,
                                                           String tenancyId) {
        return List.of();
    }

    @Override
    public void deleteByName(String actorId, String provider, String tenancyId, String name) {}

    @Override
    public void setDefault(String actorId, String provider, String tenancyId, String name) {}

    @Override
    public StaticCredentialRecord rotateByName(String actorId, String provider,
                                               String tenancyId, String name, String newCredential) {
        return new StaticCredentialRecord(actorId, tenancyId, provider, newCredential,
                                          io.casehub.platform.api.authn.CredentialType.API_KEY,
                                          java.time.Instant.now(), java.time.Instant.now(), null, null, name, false);
    }

    @Override
    public void revokeByName(String actorId, String provider, String tenancyId, String name) {}
}
