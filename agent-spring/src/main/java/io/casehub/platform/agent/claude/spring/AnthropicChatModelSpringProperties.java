package io.casehub.platform.agent.claude.spring;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.util.Optional;

@ConfigurationProperties(prefix = "casehub.platform.agent.anthropic")
public record AnthropicChatModelSpringProperties(
        Optional<String> apiKey,
        @DefaultValue("claude-sonnet-4-20250514") String defaultModel,
        @DefaultValue("8192") int maxTokens,
        @DefaultValue("true") boolean cacheSystemMessages,
        @DefaultValue("true") boolean cacheTools) {
}
