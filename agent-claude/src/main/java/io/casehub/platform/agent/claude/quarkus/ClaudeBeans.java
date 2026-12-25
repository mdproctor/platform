package io.casehub.platform.agent.claude.quarkus;

import io.casehub.platform.agent.CachePolicy;
import io.casehub.platform.agent.claude.AnthropicChatModelProperties;
import io.casehub.platform.agent.claude.AnthropicNativeChatModel;
import io.casehub.platform.agent.claude.config.AnthropicChatModelConfig;
import io.casehub.platform.agent.config.AgentManifestResult;
import io.casehub.platform.agent.router.ChatModelBackend;
import io.casehub.platform.agent.router.SimpleChatModelBackend;
import io.quarkus.runtime.Startup;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.enterprise.inject.Produces;

import java.util.Map;
import java.util.Optional;

@Startup
@ApplicationScoped
public class ClaudeBeans {


    static Map<String, String> manifestProps(Instance<AgentManifestResult> manifest, String vendor) {
        return manifest.isResolvable()
               ? manifest.get().providers().getOrDefault(vendor, Map.of())
               : Map.of();
    }


    static AnthropicChatModelProperties resolveAnthropicProperties(Map<String, String> mp,
                                                                   AnthropicChatModelConfig config) {
        return new AnthropicChatModelProperties() {
            public Optional<String> apiKey() {return config.apiKey();}

            public String defaultModel()     {return mp.getOrDefault("default-model", config.defaultModel());}

            public int maxTokens() {
                String val = mp.get("max-tokens");
                return val != null ? Integer.parseInt(val) : config.maxTokens();
            }

            public CachePolicy cachePolicy() {
                String val = mp.get("cache-policy");
                return val != null ? CachePolicy.valueOf(val) : config.cachePolicy();
            }
        };
    }

    @Produces
    @ApplicationScoped
    public ChatModelBackend anthropicChatModelBackend(AnthropicChatModelConfig config,
                                                      Instance<AgentManifestResult> manifest) {
        Map<String, String>          mp            = manifestProps(manifest, "anthropic");
        AnthropicChatModelProperties props         = resolveAnthropicProperties(mp, config);
        var                          clientBuilder = com.anthropic.client.okhttp.AnthropicOkHttpClient.builder();
        props.apiKey().ifPresent(clientBuilder::apiKey);
        AnthropicNativeChatModel chatModel = new AnthropicNativeChatModel(
                clientBuilder.build(), props.defaultModel(),
                props.maxTokens(), props.cachePolicy());
        return new SimpleChatModelBackend("claude", chatModel);
    }

    @Produces
    @ApplicationScoped
    public dev.langchain4j.model.chat.StreamingChatModel anthropicStreamingChatModel(
            AnthropicChatModelConfig config,
            Instance<AgentManifestResult> manifest) {
        Map<String, String>          mp    = manifestProps(manifest, "anthropic");
        AnthropicChatModelProperties props = resolveAnthropicProperties(mp, config);
        var builder = dev.langchain4j.model.anthropic.AnthropicStreamingChatModel.builder()
                                                                                 .modelName(props.defaultModel())
                                                                                 .maxTokens(props.maxTokens());
        props.apiKey().ifPresent(builder::apiKey);
        return builder.build();
    }


}
