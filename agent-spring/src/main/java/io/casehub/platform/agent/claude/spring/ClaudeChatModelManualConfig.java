package io.casehub.platform.agent.claude.spring;

import io.casehub.platform.agent.router.ChatModelBackend;
import io.casehub.platform.agent.router.SimpleChatModelBackend;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

@AutoConfiguration
@EnableConfigurationProperties(AnthropicChatModelSpringProperties.class)
public class ClaudeChatModelManualConfig {

    @Bean
    public ChatModelBackend chatModelBackend(
            AnthropicChatModelSpringProperties anthropicConfig,
            @Value("${casehub.platform.agent.vendor:anthropic}") String vendor,
            @Value("${casehub.platform.agent.vertex.project:}") String vertexProject,
            @Value("${casehub.platform.agent.vertex.location:us-central1}") String vertexLocation,
            @Value("${casehub.platform.agent.vertex.model:claude-sonnet-4-20250514}") String vertexModel,
            @Value("${casehub.platform.agent.vertex.max-tokens:8192}") int vertexMaxTokens,
            @Value("${casehub.platform.agent.vertex.enable-prompt-caching:true}") boolean vertexCaching) {
        dev.langchain4j.model.chat.ChatModel model = switch (vendor) {
            case "anthropic" -> {
                var builder = dev.langchain4j.model.anthropic.AnthropicChatModel.builder()
                                                                                .modelName(anthropicConfig.defaultModel())
                                                                                .maxTokens(anthropicConfig.maxTokens())
                                                                                .cacheSystemMessages(anthropicConfig.cacheSystemMessages())
                                                                                .cacheTools(anthropicConfig.cacheTools());
                anthropicConfig.apiKey().ifPresent(builder::apiKey);
                yield builder.build();
            }
            case "vertex" -> {
                if (vertexProject.isBlank()) {
                    throw new IllegalStateException(
                            "casehub.platform.agent.vertex.project is required when vendor=vertex");
                }
                yield dev.langchain4j.model.vertexai.anthropic.VertexAiAnthropicChatModel.builder()
                                                                                         .project(vertexProject)
                                                                                         .location(vertexLocation)
                                                                                         .modelName(vertexModel)
                                                                                         .maxTokens(vertexMaxTokens)
                                                                                         .enablePromptCaching(vertexCaching)
                                                                                         .build();
            }
            default -> throw new IllegalArgumentException("Unknown agent vendor: " + vendor);
        };
        return new SimpleChatModelBackend(vendor, model);
    }
}
