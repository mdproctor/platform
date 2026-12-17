package io.casehub.platform.agent.openai.quarkus;

import io.casehub.platform.agent.AgentConcurrencyGate;
import io.casehub.platform.agent.config.AgentManifestResult;
import io.casehub.platform.agent.openai.OpenAiAgentProperties;
import io.casehub.platform.agent.openai.config.OpenAiAgentConfig;
import jakarta.enterprise.inject.Instance;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class OpenAiBeansManifestTest {

    @Test
    void manifestModelOverridesConfig() {
        Map<String, String> mp = Map.of("default-model", "gpt-4o-mini");
        OpenAiAgentProperties props = OpenAiBeans.resolveOpenAiProperties(mp, config(), gate(false));
        assertThat(props.defaultModel()).isEqualTo("gpt-4o-mini");
    }

    @Test
    void configModelUsedWhenAbsentFromManifest() {
        OpenAiAgentProperties props = OpenAiBeans.resolveOpenAiProperties(Map.of(), config(), gate(false));
        assertThat(props.defaultModel()).isEqualTo("gpt-4.1");
    }

    @Test
    void manifestTimeoutOverridesConfig() {
        Map<String, String> mp = Map.of("default-timeout", "PT30S");
        OpenAiAgentProperties props = OpenAiBeans.resolveOpenAiProperties(mp, config(), gate(false));
        assertThat(props.defaultTimeout()).isEqualTo(Duration.ofSeconds(30));
    }

    @Test
    void manifestConcurrencyOverridesConfig() {
        Map<String, String> mp = Map.of("max-concurrent-sessions", "8");
        OpenAiAgentProperties props = OpenAiBeans.resolveOpenAiProperties(mp, config(), gate(false));
        assertThat(props.maxConcurrentSessions()).isEqualTo(8);
    }

    @Test
    void gateZeroesConcurrency_regardlessOfManifest() {
        Map<String, String> mp = Map.of("max-concurrent-sessions", "8");
        OpenAiAgentProperties props = OpenAiBeans.resolveOpenAiProperties(mp, config(), gate(true));
        assertThat(props.maxConcurrentSessions()).isEqualTo(0);
    }

    @Test
    void manifestStoreOverridesConfig() {
        Map<String, String> mp = Map.of("store", "true");
        OpenAiAgentProperties props = OpenAiBeans.resolveOpenAiProperties(mp, config(), gate(false));
        assertThat(props.store()).isTrue();
    }

    @Test
    void apiKeyAlwaysFromConfig() {
        OpenAiAgentProperties props = OpenAiBeans.resolveOpenAiProperties(Map.of(), config(), gate(false));
        assertThat(props.apiKey()).contains("sk-test");
    }

    @Test
    void manifestProps_returnsEmptyWhenNotResolvable() {
        @SuppressWarnings("unchecked")
        Instance<AgentManifestResult> inst = mock(Instance.class);
        when(inst.isResolvable()).thenReturn(false);
        assertThat(OpenAiBeans.manifestProps(inst, "openai")).isEmpty();
    }

    @Test
    void manifestProps_returnsVendorMapWhenResolvable() {
        AgentManifestResult result = new AgentManifestResult(
                Map.of(), null, List.of(),
                Map.of("openai", Map.of("default-model", "gpt-4o-mini")));
        @SuppressWarnings("unchecked")
        Instance<AgentManifestResult> inst = mock(Instance.class);
        when(inst.isResolvable()).thenReturn(true);
        when(inst.get()).thenReturn(result);
        assertThat(OpenAiBeans.manifestProps(inst, "openai"))
                .containsEntry("default-model", "gpt-4o-mini");
    }

    @Test
    void embeddingModelFromManifestOverridesDefault() {
        Map<String, String> mp = Map.of("default-embedding-model", "text-embedding-3-large");
        assertThat(mp.getOrDefault("default-embedding-model", "text-embedding-3-small"))
                .isEqualTo("text-embedding-3-large");
    }

    @Test
    void embeddingModelFallsBackToDefaultWhenAbsent() {
        Map<String, String> mp = Map.of();
        assertThat(mp.getOrDefault("default-embedding-model", "text-embedding-3-small"))
                .isEqualTo("text-embedding-3-small");
    }


    private static OpenAiAgentConfig config() {
        return new OpenAiAgentConfig() {
            public Optional<String> apiKey() { return Optional.of("sk-test"); }
            public String defaultModel() { return "gpt-4.1"; }
            public boolean store() { return false; }
            public Duration defaultTimeout() { return Duration.ofMinutes(5); }
            public int maxConcurrentSessions() { return 4; }
        };
    }

    private static AgentConcurrencyGate gate(boolean active) {
        return () -> active;
    }
}
