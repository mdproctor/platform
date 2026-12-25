package io.casehub.platform.agent.claude.quarkus;

import io.casehub.platform.agent.claude.config.AnthropicChatModelConfig;
import io.casehub.platform.agent.router.ChatModelBackend;
import io.casehub.platform.agent.router.SimpleChatModelBackend;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Produces;

@ApplicationScoped
public class ClaudeBeans {

    @Inject
    AnthropicChatModelConfig anthropicConfig;

    @Inject
    jakarta.enterprise.inject.Instance<VertexChatModelConfig> vertexConfig;

    @Inject
    @io.smallrye.config.ConfigMapping(prefix = "casehub.platform.agent")
    AgentVendorConfig vendorConfig;

    @Produces
    @ApplicationScoped
    public ChatModelBackend chatModelBackend() {
        String vendor = vendorConfig.vendor();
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
                var vc = vertexConfig.get();
                var builder = dev.langchain4j.model.vertexai.anthropic.VertexAiAnthropicChatModel.builder()
                                                                                                 .project(vc.project().orElseThrow(() ->
                                                                                                                                           new IllegalStateException("casehub.platform.agent.vertex.project is required when vendor=vertex")))
                                                                                                 .location(vc.location())
                                                                                                 .modelName(vc.model())
                                                                                                 .maxTokens(vc.maxTokens())
                                                                                                 .enablePromptCaching(vc.enablePromptCaching());
                yield builder.build();
            }
            default -> throw new IllegalArgumentException("Unknown agent vendor: " + vendor
                                                          + ". Supported: anthropic, vertex");
        };
        return new SimpleChatModelBackend(vendor, model);
    }

    @Produces
    @ApplicationScoped
    public dev.langchain4j.model.chat.StreamingChatModel streamingChatModel() {
        String vendor = vendorConfig.vendor();
        return switch (vendor) {
            case "anthropic" -> {
                var builder = dev.langchain4j.model.anthropic.AnthropicStreamingChatModel.builder()
                                                                                         .modelName(anthropicConfig.defaultModel())
                                                                                         .maxTokens(anthropicConfig.maxTokens());
                anthropicConfig.apiKey().ifPresent(builder::apiKey);
                yield builder.build();
            }
            case "vertex" -> {
                var vc = vertexConfig.get();
                var builder = dev.langchain4j.model.vertexai.anthropic.VertexAiAnthropicStreamingChatModel.builder()
                                                                                                          .project(vc.project().orElseThrow(() ->
                                                                                                                                                    new IllegalStateException("casehub.platform.agent.vertex.project is required when vendor=vertex")))
                                                                                                          .location(vc.location())
                                                                                                          .modelName(vc.model());
                yield builder.build();
            }
            default -> throw new IllegalArgumentException("Unknown agent vendor: " + vendor);
        };
    }

    @io.smallrye.config.ConfigMapping(prefix = "casehub.platform.agent")
    public interface AgentVendorConfig {
        @io.smallrye.config.WithDefault("anthropic")
        String vendor();
    }
}
