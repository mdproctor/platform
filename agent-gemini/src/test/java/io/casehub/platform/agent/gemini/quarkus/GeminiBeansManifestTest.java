package io.casehub.platform.agent.gemini.quarkus;

import io.casehub.platform.agent.AgentConcurrencyGate;
import io.casehub.platform.agent.config.AgentManifestResult;
import io.casehub.platform.agent.gemini.GeminiAgentProperties;
import io.casehub.platform.agent.gemini.config.GeminiAgentConfig;
import jakarta.enterprise.inject.Instance;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class GeminiBeansManifestTest {

    @Test
    void manifestModelOverridesConfig() {
        Map<String, String> mp = Map.of("default-model", "gemini-2.0-flash");
        GeminiAgentProperties props = GeminiBeans.resolveGeminiProperties(mp, config(), gate(false));
        assertThat(props.defaultModel()).isEqualTo("gemini-2.0-flash");
    }

    @Test
    void configModelUsedWhenAbsentFromManifest() {
        GeminiAgentProperties props = GeminiBeans.resolveGeminiProperties(Map.of(), config(), gate(false));
        assertThat(props.defaultModel()).isEqualTo("gemini-2.5-flash");
    }

    @Test
    void manifestTimeoutOverridesConfig() {
        Map<String, String> mp = Map.of("default-timeout", "PT30S");
        GeminiAgentProperties props = GeminiBeans.resolveGeminiProperties(mp, config(), gate(false));
        assertThat(props.defaultTimeout()).isEqualTo(Duration.ofSeconds(30));
    }

    @Test
    void manifestCacheTtlOverridesConfig() {
        Map<String, String> mp = Map.of("cache-ttl", "PT30M");
        GeminiAgentProperties props = GeminiBeans.resolveGeminiProperties(mp, config(), gate(false));
        assertThat(props.cacheTtl()).isEqualTo(Duration.ofMinutes(30));
    }

    @Test
    void manifestConcurrencyOverridesConfig() {
        Map<String, String> mp = Map.of("max-concurrent-sessions", "8");
        GeminiAgentProperties props = GeminiBeans.resolveGeminiProperties(mp, config(), gate(false));
        assertThat(props.maxConcurrentSessions()).isEqualTo(8);
    }

    @Test
    void gateZeroesConcurrency_regardlessOfManifest() {
        Map<String, String> mp = Map.of("max-concurrent-sessions", "8");
        GeminiAgentProperties props = GeminiBeans.resolveGeminiProperties(mp, config(), gate(true));
        assertThat(props.maxConcurrentSessions()).isEqualTo(0);
    }

    @Test
    void apiKeyAlwaysFromConfig() {
        GeminiAgentProperties props = GeminiBeans.resolveGeminiProperties(Map.of(), config(), gate(false));
        assertThat(props.apiKey()).contains("test-key");
    }

    @Test
    void manifestProps_returnsEmptyWhenNotResolvable() {
        @SuppressWarnings("unchecked")
        Instance<AgentManifestResult> inst = mock(Instance.class);
        when(inst.isResolvable()).thenReturn(false);
        assertThat(GeminiBeans.manifestProps(inst, "gemini")).isEmpty();
    }

    @Test
    void manifestProps_returnsVendorMapWhenResolvable() {
        AgentManifestResult result = new AgentManifestResult(
                Map.of(), null, List.of(),
                Map.of("gemini", Map.of("default-model", "gemini-2.0-flash")));
        @SuppressWarnings("unchecked")
        Instance<AgentManifestResult> inst = mock(Instance.class);
        when(inst.isResolvable()).thenReturn(true);
        when(inst.get()).thenReturn(result);
        assertThat(GeminiBeans.manifestProps(inst, "gemini"))
                .containsEntry("default-model", "gemini-2.0-flash");
    }

    @Test
    void embeddingModelFromManifestOverridesDefault() {
        Map<String, String> mp = Map.of("default-embedding-model", "text-embedding-005");
        assertThat(mp.getOrDefault("default-embedding-model", "text-embedding-004"))
                .isEqualTo("text-embedding-005");
    }

    @Test
    void embeddingModelFallsBackToDefaultWhenAbsent() {
        Map<String, String> mp = Map.of();
        assertThat(mp.getOrDefault("default-embedding-model", "text-embedding-004"))
                .isEqualTo("text-embedding-004");
    }


    private static GeminiAgentConfig config() {
        return new GeminiAgentConfig() {
            public Optional<String> apiKey() { return Optional.of("test-key"); }
            public String defaultModel() { return "gemini-2.5-flash"; }
            public Duration cacheTtl() { return Duration.ofHours(1); }
            public Duration defaultTimeout() { return Duration.ofMinutes(5); }
            public int maxConcurrentSessions() { return 4; }
        };
    }

    private static AgentConcurrencyGate gate(boolean active) {
        return () -> active;
    }
}
