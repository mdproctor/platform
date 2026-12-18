package io.casehub.platform.authn;

import io.casehub.platform.api.authn.CreateCredentialRequest;
import io.casehub.platform.api.authn.CredentialState;
import io.casehub.platform.api.authn.CredentialType;
import io.casehub.platform.api.authn.StaticCredentialRecord;
import io.casehub.platform.api.authn.StaticCredentialStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class StaticCredentialEndpointCoreTest {

    private StaticCredentialEndpointCore endpoint;
    private StubCredentialStore store;

    @BeforeEach
    void setUp() {
        store = new StubCredentialStore();
        endpoint = new StaticCredentialEndpointCore(store, new SecureRandom());
    }

    @Test
    void listCredentialsMasksCredentialValue() {
        store.allCredentials = List.of(
                new StaticCredentialRecord("user-1", "tenant-1", "my-api",
                        null, CredentialType.API_KEY,
                        Instant.now(), Instant.now()));

        var result = endpoint.listCredentials("user-1", "tenant-1");

        assertThat(result).hasSize(1);
        assertThat(result.get(0).provider()).isEqualTo("my-api");
        assertThat(result.get(0).type()).isEqualTo(CredentialType.API_KEY);
        assertThat(result.get(0).credential()).isNull();
    }

    @Test
    void createCredentialReturnsRawValue() {
        var request = new CreateCredentialRequest("my-api", CredentialType.API_KEY, null);

        var result = endpoint.createCredential(request, "user-1", "tenant-1");

        assertThat(result.credential()).isNotNull().isNotEmpty();
        assertThat(result.credential()).hasSize(64);
        assertThat(result.provider()).isEqualTo("my-api");
        assertThat(result.type()).isEqualTo(CredentialType.API_KEY);
        assertThat(result.state()).isEqualTo(CredentialState.ACTIVE);
    }

    @Test
    void createCredentialStoresRecord() {
        var request = new CreateCredentialRequest("my-api", CredentialType.PERSONAL_ACCESS_TOKEN, null);

        endpoint.createCredential(request, "user-1", "tenant-1");

        assertThat(store.storedRecords).hasSize(1);
        var stored = store.storedRecords.get(0);
        assertThat(stored.actorId()).isEqualTo("user-1");
        assertThat(stored.tenancyId()).isEqualTo("tenant-1");
        assertThat(stored.provider()).isEqualTo("my-api");
        assertThat(stored.credential()).isNotNull();
        assertThat(stored.type()).isEqualTo(CredentialType.PERSONAL_ACCESS_TOKEN);
    }

    @Test
    void createCredentialWithExpiry() {
        var expiry = Instant.now().plusSeconds(86400);
        var request = new CreateCredentialRequest("my-api", CredentialType.BOT_TOKEN, expiry);

        var result = endpoint.createCredential(request, "user-1", "tenant-1");

        assertThat(result.expiresAt()).isEqualTo(expiry);
    }

    @Test
    void rotateCredentialReturnsGeneratedRawValue() {
        store.rotateResult = new StaticCredentialRecord("user-1", "tenant-1", "my-api",
                null, CredentialType.API_KEY,
                Instant.now(), Instant.now(), CredentialState.ACTIVE, null);

        var result = endpoint.rotateCredential("my-api", "user-1", "tenant-1");

        assertThat(result.credential()).isNotNull().hasSize(64);
        assertThat(result.credential()).isEqualTo(store.rotatedNewCredential);
        assertThat(result.provider()).isEqualTo("my-api");
        assertThat(result.state()).isEqualTo(CredentialState.ACTIVE);
    }

    @Test
    void rotateCredentialPassesGeneratedValueToStore() {
        store.rotateResult = new StaticCredentialRecord("user-1", "tenant-1", "my-api",
                "ignored", CredentialType.API_KEY,
                Instant.now(), Instant.now(), CredentialState.ACTIVE, null);

        endpoint.rotateCredential("my-api", "user-1", "tenant-1");

        assertThat(store.rotatedNewCredential).isNotNull().hasSize(64);
    }

    @Test
    void revokeCredentialDelegatesToStore() {
        endpoint.revokeCredential("my-api", "user-1", "tenant-1");

        assertThat(store.revokedProvider).isEqualTo("my-api");
        assertThat(store.revokedActor).isEqualTo("user-1");
        assertThat(store.revokedTenant).isEqualTo("tenant-1");
    }

    @Test
    void rotateCredentialByNamePassesNameToStore() {
        store.rotateByNameResult = new StaticCredentialRecord("user-1", "tenant-1", "openai",
                                                              null, CredentialType.API_KEY,
                                                              Instant.now(), Instant.now(), CredentialState.ACTIVE, null, "work", true);

        var result = endpoint.rotateCredentialByName("openai", "work", "user-1", "tenant-1");

        assertThat(store.rotateByNameName).isEqualTo("work");
        assertThat(store.rotateByNameNewCredential).isNotNull().hasSize(64);
        assertThat(result.credential()).isEqualTo(store.rotateByNameNewCredential);
        assertThat(result.name()).isEqualTo("work");
    }

    @Test
    void revokeCredentialByNamePassesNameToStore() {
        endpoint.revokeCredentialByName("openai", "work", "user-1", "tenant-1");

        assertThat(store.revokedProvider).isEqualTo("openai");
        assertThat(store.revokeByNameName).isEqualTo("work");
        assertThat(store.revokedActor).isEqualTo("user-1");
        assertThat(store.revokedTenant).isEqualTo("tenant-1");
    }


    private static class StubCredentialStore implements StaticCredentialStore {
        List<StaticCredentialRecord> allCredentials = List.of();
        List<StaticCredentialRecord> storedRecords = new ArrayList<>();
        StaticCredentialRecord rotateResult;
        String rotatedNewCredential;
        String revokedProvider;
        String revokedActor;
        String revokedTenant;

        @Override
        public void store(StaticCredentialRecord record) {
            storedRecords.add(record);
        }

        @Override
        public Optional<StaticCredentialRecord> find(String actorId, String provider, String tenancyId) {
            return Optional.empty();
        }

        @Override
        public List<StaticCredentialRecord> findAll(String actorId, String tenancyId) {
            return allCredentials;
        }

        @Override
        public void delete(String actorId, String provider, String tenancyId) {}

        @Override
        public StaticCredentialRecord rotate(String actorId, String provider,
                String tenancyId, String newCredential) {
            rotatedNewCredential = newCredential;
            return rotateResult;
        }

        @Override
        public void revoke(String actorId, String provider, String tenancyId) {
            revokedProvider = provider;
            revokedActor = actorId;
            revokedTenant = tenancyId;
        }

        StaticCredentialRecord rotateByNameResult;
        String                 rotateByNameNewCredential;
        String                 rotateByNameName;
        String                 revokeByNameName;

        @Override
        public StaticCredentialRecord rotateByName(String actorId, String provider,
                                                   String tenancyId, String name, String newCredential) {
            rotateByNameNewCredential = newCredential;
            rotateByNameName          = name;
            return rotateByNameResult;
        }

        @Override
        public void revokeByName(String actorId, String provider, String tenancyId, String name) {
            revokedProvider  = provider;
            revokedActor     = actorId;
            revokedTenant    = tenancyId;
            revokeByNameName = name;
        }
    }
}
