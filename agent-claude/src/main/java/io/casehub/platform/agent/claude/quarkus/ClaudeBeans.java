package io.casehub.platform.agent.claude.quarkus;

import io.casehub.platform.agent.AgentConcurrencyGate;
import io.casehub.platform.agent.CachePolicy;
import io.casehub.platform.agent.claude.AnthropicChatModelProperties;
import io.casehub.platform.agent.claude.AnthropicNativeChatModel;
import io.casehub.platform.agent.claude.ClaudeAgentClient;
import io.casehub.platform.agent.claude.ClaudeAgentProperties;
import io.casehub.platform.agent.claude.ClaudeAgentProvider;
import io.casehub.platform.agent.claude.config.AnthropicChatModelConfig;
import io.casehub.platform.agent.claude.config.ClaudeAgentConfig;
import io.casehub.platform.agent.config.AgentManifestResult;
import io.casehub.platform.agent.router.ChatModelBackend;
import io.casehub.platform.agent.router.SimpleChatModelBackend;
import io.quarkus.runtime.Startup;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.enterprise.inject.Produces;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;

@Startup
@ApplicationScoped
public class ClaudeBeans {

    private ClaudeAgentClient client;


    static Map<String, String> manifestProps(Instance<AgentManifestResult> manifest, String vendor) {
        return manifest.isResolvable()
               ? manifest.get().providers().getOrDefault(vendor, Map.of())
               : Map.of();
    }


    static ClaudeAgentProperties resolveClaudeCliProperties(Map<String, String> mp,
                                                            ClaudeAgentConfig config,
                                                            AgentConcurrencyGate gate) {
        return new ClaudeAgentProperties() {
            public Optional<String> binaryPath() {return config.binaryPath();}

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
    public ClaudeAgentClient claudeAgentClient(ClaudeAgentConfig config, AgentConcurrencyGate gate,
                                               Instance<AgentManifestResult> manifest) {
        Map<String, String>   mp    = manifestProps(manifest, "claude");
        ClaudeAgentProperties props = resolveClaudeCliProperties(mp, config, gate);
        client = new ClaudeAgentClient(props);
        return client;
    }

    @Produces
    @ApplicationScoped
    public ClaudeAgentProvider claudeAgentProvider(ClaudeAgentClient client) {
        return new ClaudeAgentProvider(client);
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


    @PostConstruct
    void validateBinary() {
        if (client != null) {
            client.validateBinary();
        }
    }

    @PreDestroy
    void shutdown() {
        if (client != null) {
            client.shutdown();
        }
    }
}
