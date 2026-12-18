package io.casehub.platform.api.authn;

import java.util.List;
import java.util.Optional;

public interface StaticCredentialStore {
    void store(StaticCredentialRecord record);
    Optional<StaticCredentialRecord> find(String actorId, String provider, String tenancyId);
    List<StaticCredentialRecord> findAll(String actorId, String tenancyId);
    void delete(String actorId, String provider, String tenancyId);

    default Optional<StaticCredentialRecord> lookup(String credential) {
        return Optional.empty();
    }

    default StaticCredentialRecord rotate(String actorId, String provider,
            String tenancyId, String newCredential) {
        throw new UnsupportedOperationException("rotate not supported");
    }

    default void revoke(String actorId, String provider, String tenancyId) {
        throw new UnsupportedOperationException("revoke not supported");
    }

    default StaticCredentialRecord rotateByName(String actorId, String provider,
                                                String tenancyId, String name, String newCredential) {
        throw new UnsupportedOperationException("rotateByName not supported");
    }

    default void revokeByName(String actorId, String provider, String tenancyId, String name) {
        throw new UnsupportedOperationException("revokeByName not supported");
    }


    default Optional<StaticCredentialRecord> findByName(String actorId, String provider,
                                                        String tenancyId, String name) {
        return Optional.empty();
    }

    default List<StaticCredentialRecord> findAllForProvider(String actorId, String provider,
                                                            String tenancyId) {
        return List.of();
    }

    default void deleteByName(String actorId, String provider, String tenancyId, String name) {
        throw new UnsupportedOperationException("deleteByName not supported");
    }

    default void setDefault(String actorId, String provider, String tenancyId, String name) {
        throw new UnsupportedOperationException("setDefault not supported");
    }
}
