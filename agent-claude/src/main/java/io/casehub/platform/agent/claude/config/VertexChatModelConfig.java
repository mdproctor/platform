package io.casehub.platform.agent.claude.config;

import io.smallrye.config.ConfigMapping;
import io.smallrye.config.WithDefault;

import java.util.Optional;

@ConfigMapping(prefix = "casehub.platform.agent.vertex")
public interface VertexChatModelConfig {

    Optional<String> project();

    @WithDefault("us-central1")
    String location();

    @WithDefault("claude-sonnet-4-20250514")
    String model();

    @WithDefault("8192")
    int maxTokens();

    @WithDefault("true")
    boolean enablePromptCaching();
}
