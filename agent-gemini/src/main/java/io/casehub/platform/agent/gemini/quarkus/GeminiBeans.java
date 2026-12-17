package io.casehub.platform.agent.gemini.quarkus;

import io.casehub.platform.agent.AgentConcurrencyGate;
import io.casehub.platform.agent.config.AgentManifestResult;
import io.casehub.platform.agent.gemini.GeminiAgentBackend;
import io.casehub.platform.agent.gemini.GeminiAgentProperties;
import io.casehub.platform.agent.gemini.GeminiNativeChatModel;
import io.casehub.platform.agent.gemini.config.GeminiAgentConfig;
import io.casehub.platform.agent.router.ChatModelBackend;
import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.enterprise.inject.Produces;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;

@ApplicationScoped
public class GeminiBeans {

    private GeminiAgentBackend backend;


    static Map<String, String> manifestProps(Instance<AgentManifestResult> manifest, String vendor) {
        return manifest.isResolvable()
               ? manifest.get().providers().getOrDefault(vendor, Map.of())
               : Map.of();
    }


    static GeminiAgentProperties resolveGeminiProperties(Map<String, String> mp,
                                                         GeminiAgentConfig config,
                                                         AgentConcurrencyGate gate) {
        return new GeminiAgentProperties() {
            public Optional<String> apiKey() {return config.apiKey();}

            public String defaultModel()     {return mp.getOrDefault("default-model", config.defaultModel());}

            public Duration cacheTtl() {
                String val = mp.get("cache-ttl");
                return val != null ? Duration.parse(val) : config.cacheTtl();
            }

            public Duration defaultTimeout() {
                String val = mp.get("default-timeout");
                return val != null ? Duration.parse(val) : config.defaultTimeout();
            }

            public int maxConcurrentSessions() {
                if (gate.isActive()) {return 0;}
                String val = mp.get("max-concurrent-sessions");
                return val != null ? Integer.parseInt(val) : config.maxConcurrentSessions();
            }
        };
    }

    @Produces
    @ApplicationScoped
    public GeminiAgentBackend geminiAgentBackend(GeminiAgentConfig config, AgentConcurrencyGate gate,
                                                 Instance<AgentManifestResult> manifest) {
        Map<String, String>   mp    = manifestProps(manifest, "gemini");
        GeminiAgentProperties props = resolveGeminiProperties(mp, config, gate);
        backend = new GeminiAgentBackend(props);
        return backend;
    }

    @Produces
    @ApplicationScoped
    public ChatModelBackend geminiChatModelBackend(GeminiAgentConfig config,
                                                   Instance<AgentManifestResult> manifest) {
        Map<String, String> mp            = manifestProps(manifest, "gemini");
        var                 clientBuilder = com.google.genai.Client.builder();
        config.apiKey().ifPresent(clientBuilder::apiKey);
        String                model      = mp.getOrDefault("default-model", config.defaultModel());
        String                timeoutVal = mp.get("default-timeout");
        Duration              timeout    = timeoutVal != null ? Duration.parse(timeoutVal) : config.defaultTimeout();
        GeminiNativeChatModel chatModel  = new GeminiNativeChatModel(clientBuilder.build(), model, timeout);
        return new io.casehub.platform.agent.router.SimpleChatModelBackend("gemini", chatModel);
    }

    @Produces
    @ApplicationScoped
    public io.casehub.platform.agent.router.EmbeddingModelBackend geminiEmbeddingModelBackend(
            GeminiAgentConfig config, Instance<AgentManifestResult> manifest) {
        Map<String, String> mp            = manifestProps(manifest, "gemini");
        var                 clientBuilder = com.google.genai.Client.builder();
        config.apiKey().ifPresent(clientBuilder::apiKey);
        String model = mp.getOrDefault("default-embedding-model", "text-embedding-004");
        io.casehub.platform.agent.gemini.GeminiNativeEmbeddingModel embeddingModel =
                new io.casehub.platform.agent.gemini.GeminiNativeEmbeddingModel(
                        clientBuilder.build(), model, null);
        return new io.casehub.platform.agent.router.SimpleEmbeddingModelBackend("gemini", embeddingModel);
    }


    @PreDestroy
    void shutdown() {
        if (backend != null) {
            backend.shutdown();
        }
    }
}
