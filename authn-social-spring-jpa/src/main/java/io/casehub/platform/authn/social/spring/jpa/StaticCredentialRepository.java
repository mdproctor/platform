package io.casehub.platform.authn.social.spring.jpa;

import io.casehub.platform.api.authn.CredentialState;
import io.casehub.platform.authn.social.jpa.StaticCredentialEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface StaticCredentialRepository extends JpaRepository<StaticCredentialEntity, String> {

    List<StaticCredentialEntity> findByActorIdAndTenancyIdAndStatus(
            String actorId, String tenancyId, CredentialState status);

    Optional<StaticCredentialEntity> findByActorIdAndProviderAndTenancyIdAndStatus(
            String actorId, String provider, String tenancyId, CredentialState status);

    @Query("SELECT e FROM StaticCredentialEntity e WHERE e.credentialHash = :hash " +
           "AND e.status IN :statuses AND (e.expiresAt IS NULL OR e.expiresAt > :now)")
    Optional<StaticCredentialEntity> findByCredentialHashAndStatusInAndNotExpired(
            String hash, List<CredentialState> statuses, Instant now);

    List<StaticCredentialEntity> findByActorIdAndProviderAndTenancyIdAndStatusNot(
            String actorId, String provider, String tenancyId, CredentialState status);

    @Modifying
    @Query("UPDATE StaticCredentialEntity SET status = :newStatus, updatedAt = :now " +
           "WHERE actorId = :actorId AND provider = :provider " +
           "AND tenancyId = :tenancyId AND status != :newStatus")
    int revokeByActorIdAndProviderAndTenancyId(
            String actorId, String provider, String tenancyId,
            CredentialState newStatus, Instant now);

    @Modifying
    void deleteByActorIdAndProviderAndTenancyId(
            String actorId, String provider, String tenancyId);


    @Modifying(clearAutomatically = true)
    @Query("DELETE FROM StaticCredentialEntity e WHERE e.status = :status AND e.updatedAt < :cutoff")
    int deleteByStatusAndUpdatedAtBefore(CredentialState status, Instant cutoff);

    @Modifying(clearAutomatically = true)
    @Query("DELETE FROM StaticCredentialEntity e WHERE e.status = :status AND e.expiresAt IS NOT NULL AND e.expiresAt < :cutoff")
    int deleteByStatusAndExpiredBefore(CredentialState status, Instant cutoff);


    Optional<StaticCredentialEntity> findByActorIdAndProviderAndTenancyIdAndNameAndStatus(
            String actorId, String provider, String tenancyId, String name, CredentialState status);

    List<StaticCredentialEntity> findAllByActorIdAndProviderAndTenancyIdAndStatus(
            String actorId, String provider, String tenancyId, CredentialState status);

    @Modifying
    void deleteByActorIdAndProviderAndTenancyIdAndName(
            String actorId, String provider, String tenancyId, String name);

    @Modifying
    @Query("UPDATE StaticCredentialEntity SET isDefault = false, updatedAt = :now " +
           "WHERE actorId = :actorId AND provider = :provider " +
           "AND tenancyId = :tenancyId AND isDefault = true")
    int clearDefaultByActorIdAndProviderAndTenancyId(
            String actorId, String provider, String tenancyId, Instant now);

    @Modifying
    @Query("UPDATE StaticCredentialEntity SET isDefault = true, updatedAt = :now " +
           "WHERE actorId = :actorId AND provider = :provider " +
           "AND tenancyId = :tenancyId AND name = :name AND status = :status")
    int setDefaultByActorIdAndProviderAndTenancyIdAndName(
            String actorId, String provider, String tenancyId, String name,
            CredentialState status, Instant now);

    Optional<StaticCredentialEntity> findByActorIdAndProviderAndTenancyIdAndStatusAndIsDefault(
            String actorId, String provider, String tenancyId, CredentialState status, boolean isDefault);

    Optional<StaticCredentialEntity> findFirstByActorIdAndProviderAndTenancyIdAndStatusOrderByCreatedAtAsc(
            String actorId, String provider, String tenancyId, CredentialState status);

    List<StaticCredentialEntity> findByActorIdAndProviderAndTenancyIdAndNameAndStatusNot(
            String actorId, String provider, String tenancyId, String name, CredentialState status);

    @Modifying
    @Query("UPDATE StaticCredentialEntity SET status = :newStatus, updatedAt = :now " +
           "WHERE actorId = :actorId AND provider = :provider " +
           "AND tenancyId = :tenancyId AND name = :name AND status != :newStatus")
    int revokeByActorIdAndProviderAndTenancyIdAndName(
            String actorId, String provider, String tenancyId, String name,
            CredentialState newStatus, Instant now);

}
