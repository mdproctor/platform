package io.casehub.platform.agent.claude.config;

import io.smallrye.config.ConfigMapping;
import io.smallrye.config.WithDefault;

import java.util.Optional;

@ConfigMapping(prefix = "casehub.platform.agent.anthropic")
public interface AnthropicChatModelConfig {

    Optional<String> apiKey();

    @WithDefault("claude-sonnet-4-20250514")
    String defaultModel();

    @WithDefault("8192")
    int maxTokens();

    @WithDefault("true")
    boolean cacheSystemMessages();

    @WithDefault("true")
    boolean cacheTools();
}
