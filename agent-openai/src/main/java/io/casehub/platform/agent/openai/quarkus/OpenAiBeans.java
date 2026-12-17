package io.casehub.platform.agent.openai.quarkus;

import io.casehub.platform.agent.AgentConcurrencyGate;
import io.casehub.platform.agent.config.AgentManifestResult;
import io.casehub.platform.agent.openai.OpenAiAgentBackend;
import io.casehub.platform.agent.openai.OpenAiAgentProperties;
import io.casehub.platform.agent.openai.OpenAiNativeChatModel;
import io.casehub.platform.agent.openai.OpenAiNativeEmbeddingModel;
import io.casehub.platform.agent.openai.config.OpenAiAgentConfig;
import io.casehub.platform.agent.router.ChatModelBackend;
import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.enterprise.inject.Produces;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;

@ApplicationScoped
public class OpenAiBeans {

    private OpenAiAgentBackend backend;


    static Map<String, String> manifestProps(Instance<AgentManifestResult> manifest, String vendor) {
        return manifest.isResolvable()
               ? manifest.get().providers().getOrDefault(vendor, Map.of())
               : Map.of();
    }


    static OpenAiAgentProperties resolveOpenAiProperties(Map<String, String> mp,
                                                         OpenAiAgentConfig config,
                                                         AgentConcurrencyGate gate) {
        return new OpenAiAgentProperties() {
            public Optional<String> apiKey() {return config.apiKey();}

            public String defaultModel()     {return mp.getOrDefault("default-model", config.defaultModel());}

            public boolean store() {
                String val = mp.get("store");
                return val != null ? Boolean.parseBoolean(val) : config.store();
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
    public OpenAiAgentBackend openAiAgentBackend(OpenAiAgentConfig config, AgentConcurrencyGate gate,
                                                 Instance<AgentManifestResult> manifest) {
        Map<String, String>   mp    = manifestProps(manifest, "openai");
        OpenAiAgentProperties props = resolveOpenAiProperties(mp, config, gate);
        backend = new OpenAiAgentBackend(props);
        return backend;
    }

    @Produces
    @ApplicationScoped
    public ChatModelBackend openAiChatModelBackend(OpenAiAgentConfig config,
                                                   Instance<AgentManifestResult> manifest) {
        Map<String, String> mp            = manifestProps(manifest, "openai");
        var                 clientBuilder = com.openai.client.okhttp.OpenAIOkHttpClient.builder();
        config.apiKey().ifPresent(clientBuilder::apiKey);
        String   model      = mp.getOrDefault("default-model", config.defaultModel());
        String   timeoutVal = mp.get("default-timeout");
        Duration timeout    = timeoutVal != null ? Duration.parse(timeoutVal) : config.defaultTimeout();
        String   storeVal   = mp.get("store");
        boolean  store      = storeVal != null ? Boolean.parseBoolean(storeVal) : config.store();
        OpenAiNativeChatModel chatModel = new OpenAiNativeChatModel(
                clientBuilder.build(), model, timeout, store);
        return new io.casehub.platform.agent.router.SimpleChatModelBackend("openai", chatModel);
    }

    @Produces
    @ApplicationScoped
    public io.casehub.platform.agent.router.EmbeddingModelBackend openAiEmbeddingModelBackend(
            OpenAiAgentConfig config, Instance<AgentManifestResult> manifest) {
        Map<String, String> mp            = manifestProps(manifest, "openai");
        var                 clientBuilder = com.openai.client.okhttp.OpenAIOkHttpClient.builder();
        config.apiKey().ifPresent(clientBuilder::apiKey);
        String model = mp.getOrDefault("default-embedding-model", "text-embedding-3-small");
        OpenAiNativeEmbeddingModel embeddingModel = new OpenAiNativeEmbeddingModel(
                clientBuilder.build(), model, null);
        return new io.casehub.platform.agent.router.SimpleEmbeddingModelBackend("openai", embeddingModel);
    }


    @PreDestroy
    void shutdown() {
        if (backend != null) {
            backend.shutdown();
        }
    }
}
