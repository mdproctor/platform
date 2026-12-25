package io.casehub.yaml.step.plugin;

import io.casehub.yaml.plugin.api.Action;
import io.casehub.yaml.plugin.api.Definition;
import io.casehub.yaml.plugin.api.Result;
import io.casehub.yaml.plugin.api.ServiceRegistry;

import java.util.Map;

public final class AgentInvokePlugin implements Action {

    public static Definition definition() {
        return Definition.of("agent-invoke")
                .description("Single-shot agent invocation (open → query → close)")
                .execute(new AgentInvokePlugin())
                .build();
    }

    @Override
    public Result execute(Map<String, Object> params, ServiceRegistry services) {
        dev.langchain4j.model.chat.ChatModel chatModel;
        try {
            chatModel = services.lookup(dev.langchain4j.model.chat.ChatModel.class);
        } catch (IllegalArgumentException e) {
            return Result.failed("No ChatModel registered — agent-invoke requires a chat model");
        }

        String prompt = (String) params.get("prompt");
        if (prompt == null || prompt.isBlank()) {
            return Result.failed("agent-invoke requires a 'prompt' parameter");
        }

        try {
            long start = System.nanoTime();
            var request = dev.langchain4j.model.chat.request.ChatRequest.builder()
                                                                        .messages(dev.langchain4j.data.message.UserMessage.from(prompt)).build();
            var  response   = chatModel.chat(request);
            long durationMs = (System.nanoTime() - start) / 1_000_000;

            String text = response.aiMessage() != null ? response.aiMessage().text() : "";
            int tokens = response.tokenUsage() != null && response.tokenUsage().outputTokenCount() != null
                         ? response.tokenUsage().outputTokenCount() : 0;

            return Result.of(Map.of(
                    "text", text,
                    "tokens", tokens,
                    "duration", durationMs
                                   ));
        } catch (Exception e) {
            return Result.failed("Agent invocation failed: " + e.getMessage());
        }
    }
}
