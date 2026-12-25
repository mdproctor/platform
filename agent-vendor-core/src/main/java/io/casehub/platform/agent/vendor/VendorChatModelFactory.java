package io.casehub.platform.agent.vendor;

import dev.langchain4j.model.anthropic.AnthropicChatModel;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.vertexai.anthropic.VertexAiAnthropicChatModel;

import java.util.Map;
import java.util.function.Consumer;

public class VendorChatModelFactory {

    public static ChatModel create(String vendor, Map<String, String> properties) {
        return switch (vendor.toLowerCase()) {
            case "anthropic", "claude" -> buildAnthropic(properties);
            case "vertex" -> buildVertex(properties);
            default -> throw new IllegalArgumentException("Unknown vendor: " + vendor);
        };
    }

    public static dev.langchain4j.model.chat.StreamingChatModel createStreaming(String vendor, Map<String, String> properties) {
        return switch (vendor.toLowerCase()) {
            case "anthropic", "claude" -> buildAnthropicStreaming(properties);
            case "vertex" -> buildVertexStreaming(properties);
            default -> throw new IllegalArgumentException("Unknown streaming vendor: " + vendor);
        };
    }

    private static dev.langchain4j.model.chat.StreamingChatModel buildAnthropicStreaming(Map<String, String> props) {
        var builder = dev.langchain4j.model.anthropic.AnthropicStreamingChatModel.builder()
                                                                                 .apiKey(requireProp(props, "credential"));
        ifProp(props, "model", builder::modelName);
        return builder.build();
    }

    private static dev.langchain4j.model.chat.StreamingChatModel buildVertexStreaming(Map<String, String> props) {
        var builder = dev.langchain4j.model.vertexai.anthropic.VertexAiAnthropicStreamingChatModel.builder()
                                                                                                  .project(requireProp(props, "project"))
                                                                                                  .location(requireProp(props, "location"));
        ifProp(props, "model", builder::modelName);
        return builder.build();
    }


    private static ChatModel buildAnthropic(Map<String, String> props) {
        var builder = AnthropicChatModel.builder()
                .apiKey(requireProp(props, "credential"));
        ifProp(props, "model", builder::modelName);
        if ("true".equals(props.get("cacheSystemMessages"))) builder.cacheSystemMessages(true);
        if ("true".equals(props.get("cacheTools"))) builder.cacheTools(true);
        return builder.build();
    }

    private static ChatModel buildVertex(Map<String, String> props) {
        var builder = VertexAiAnthropicChatModel.builder()
                .project(requireProp(props, "project"))
                .location(requireProp(props, "location"));
        ifProp(props, "model", builder::modelName);
        if ("true".equals(props.get("enablePromptCaching"))) builder.enablePromptCaching(true);
        return builder.build();
    }

    private static String requireProp(Map<String, String> props, String key) {
        String val = props.get(key);
        if (val == null || val.isBlank()) {
            throw new IllegalArgumentException("Required property missing: " + key
                    + " (must provide credential/project/location for vendor)");
        }
        return val;
    }

    private static void ifProp(Map<String, String> props, String key, Consumer<String> setter) {
        String val = props.get(key);
        if (val != null && !val.isBlank()) setter.accept(val);
    }
}
