package io.casehub.platform.authn;

import io.casehub.platform.api.credentials.AgentCredentialResolver;
import io.casehub.platform.api.credentials.CredentialAvailability;
import io.casehub.platform.api.credentials.CredentialResolutionResult;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class CredentialResolutionEndpointCoreTest {

    @Test
    void resolveWithoutCredentialNameUsesDefaultResolution() {
        var recorder = new RecordingResolver();
        var endpoint = new CredentialResolutionEndpointCore(recorder);

        endpoint.resolve("openai", "actor-1", "tenant-1", null);

        assertThat(recorder.lastProvider).isEqualTo("openai");
        assertThat(recorder.usedNameOverload).isFalse();
    }

    @Test
    void resolveWithBlankCredentialNameUsesDefaultResolution() {
        var recorder = new RecordingResolver();
        var endpoint = new CredentialResolutionEndpointCore(recorder);

        endpoint.resolve("openai", "actor-1", "tenant-1", "  ");

        assertThat(recorder.usedNameOverload).isFalse();
    }

    @Test
    void resolveWithCredentialNameUsesNameOverload() {
        var recorder = new RecordingResolver();
        var endpoint = new CredentialResolutionEndpointCore(recorder);

        endpoint.resolve("openai", "actor-1", "tenant-1", "work");

        assertThat(recorder.lastProvider).isEqualTo("openai");
        assertThat(recorder.lastCredentialName).isEqualTo("work");
        assertThat(recorder.usedNameOverload).isTrue();
    }

    static class RecordingResolver implements AgentCredentialResolver {
        String lastProvider;
        String lastCredentialName;
        boolean usedNameOverload;

        @Override
        public CredentialResolutionResult resolve(String provider, String actorId, String tenancyId) {
            lastProvider = provider;
            usedNameOverload = false;
            return new CredentialResolutionResult.NotFound(provider);
        }

        @Override
        public CredentialResolutionResult resolve(String provider, String actorId,
                                                   String tenancyId, String credentialName) {
            lastProvider = provider;
            lastCredentialName = credentialName;
            usedNameOverload = true;
            return new CredentialResolutionResult.NotFound(provider);
        }

        @Override
        public List<CredentialAvailability> listAvailable(String actorId, String tenancyId) {
            return List.of();
        }
    }
}
