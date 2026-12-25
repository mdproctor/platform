package io.casehub.yaml.step.handler;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.casehub.eidos.api.AgentDescriptor;
import io.casehub.eidos.api.spi.AgentDescriptorRegistrar;
import io.casehub.yaml.core.step.Declaration;
import io.casehub.yaml.core.step.InvokeBinding;
import io.casehub.yaml.plugin.api.Action;
import io.casehub.yaml.plugin.api.Result;
import io.casehub.yaml.step.InvokeHandler;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class AgentInvokeHandler implements InvokeHandler {

    private final ObjectMapper                   objectMapper;
    private final dev.langchain4j.model.chat.ChatModel chatModel;
    private final List<AgentDescriptorRegistrar> registrars;
    private final Duration                       defaultTimeout;

    public AgentInvokeHandler(ObjectMapper objectMapper,
                              dev.langchain4j.model.chat.ChatModel chatModel,
                              List<AgentDescriptorRegistrar> registrars) {
        this(objectMapper, chatModel, registrars, Duration.ofSeconds(60));
    }

    public AgentInvokeHandler(ObjectMapper objectMapper,
                              dev.langchain4j.model.chat.ChatModel chatModel,
                              List<AgentDescriptorRegistrar> registrars,
                              Duration defaultTimeout) {
        this.objectMapper   = objectMapper;
        this.chatModel      = chatModel;
        this.registrars     = registrars != null ? registrars : List.of();
        this.defaultTimeout = defaultTimeout != null ? defaultTimeout : Duration.ofSeconds(60);
    }

    @Override
    public boolean supports(InvokeBinding binding) {
        return binding instanceof InvokeBinding.Agent;
    }

    @Override
    public Action create(Declaration declaration, InvokeBinding binding) {
        InvokeBinding.Agent agent = (InvokeBinding.Agent) binding;
        return (params, services) -> executeAgent(agent, declaration, params);
    }

    @SuppressWarnings("unchecked")
    private Result executeAgent(InvokeBinding.Agent agent, Declaration declaration,
                                Map<String, Object> params) {
        if (chatModel == null) {
            return Result.failed("ChatModel not available");
        }

        try {
            AgentDescriptor descriptor = agent.descriptor() != null
                                         ? resolveDescriptor(agent.descriptor()) : null;

            String systemPrompt = agent.system() != null
                                  ? agent.system() : buildSystemPrompt(descriptor);
            String userPrompt = agent.user() != null
                                ? agent.user() : "Execute with the following inputs: "
                                                 + objectMapper.writeValueAsString(params);

            String model = agent.model();
            if (model == null && descriptor != null && descriptor.modelFamily() != null) {
                model = descriptor.modelFamily();
            }

            var messages = new java.util.ArrayList<dev.langchain4j.data.message.ChatMessage>();
            if (systemPrompt != null && !systemPrompt.isEmpty()) {
                messages.add(dev.langchain4j.data.message.SystemMessage.from(systemPrompt));
            }
            messages.add(dev.langchain4j.data.message.UserMessage.from(userPrompt));
            var requestBuilder = dev.langchain4j.model.chat.request.ChatRequest.builder().messages(messages);
            if (model != null) {
                requestBuilder.parameters(dev.langchain4j.model.chat.request.ChatRequestParameters.builder()
                                                                                                  .modelName(model).build());
            }

            var response = chatModel.chat(requestBuilder.build());

            String              responseText = response.aiMessage() != null ? response.aiMessage().text() : "";
            Map<String, Object> metadata     = new LinkedHashMap<>();
            metadata.put("descriptor", agent.descriptor());
            if (response.tokenUsage() != null) {
                if (response.tokenUsage().inputTokenCount() != null) {
                    metadata.put("inputTokens", response.tokenUsage().inputTokenCount());
                }
                if (response.tokenUsage().outputTokenCount() != null) {
                    metadata.put("outputTokens", response.tokenUsage().outputTokenCount());
                }
            }

            if (agent.structuredOutput()) {
                Map<String, Object> parsed = objectMapper.readValue(responseText, LinkedHashMap.class);
                return Result.of(parsed, metadata);
            }

            return Result.of(Map.of("response", responseText), metadata);

        } catch (io.casehub.platform.agent.AgentTimeoutException e) {
            return Result.failed("Agent timed out: " + e.getMessage(), "timeout",
                                 Map.of("timeout", e.timeout().toString()));
        } catch (io.casehub.platform.agent.AgentRateLimitException e) {
            return Result.failed("Agent rate limited: " + e.getMessage(), "rate-limit",
                                 Map.of("permitsPerSecond", e.permitsPerSecond(), "retryAfterMs", e.retryAfterMillis()));
        } catch (io.casehub.platform.agent.AgentSessionLimitException e) {
            return Result.failed("Agent session limit: " + e.getMessage(), "session-limit",
                                 Map.of("limit", e.limit()));
        } catch (io.casehub.platform.agent.AgentProcessException e) {
            return Result.failed("Agent process error: " + e.getMessage(), "infrastructure");
        } catch (Exception e) {
            return Result.failed("Agent invocation failed: " + e.getMessage(), "action-failed");
        }
    }

    private AgentDescriptor resolveDescriptor(String descriptorRef) {
        for (AgentDescriptorRegistrar registrar : registrars) {
            for (AgentDescriptor d : registrar.descriptors()) {
                if (descriptorRef.equals(d.agentId()) || descriptorRef.equals(d.name())) {
                    return d;
                }
            }
        }
        return null;
    }

    private String buildSystemPrompt(AgentDescriptor descriptor) {
        if (descriptor == null) {
            return "You are a helpful assistant.";
        }
        StringBuilder sb = new StringBuilder();
        if (descriptor.briefing() != null) {
            sb.append(descriptor.briefing());
        }
        if (!descriptor.goals().isEmpty()) {
            sb.append("\n\nGoals:\n");
            for (var goal : descriptor.goals()) {
                sb.append("- ").append(goal.name());
                if (goal.description() != null) {sb.append(": ").append(goal.description());}
                sb.append("\n");
            }
        }
        if (!descriptor.constraints().isEmpty()) {
            sb.append("\nConstraints:\n");
            for (var constraint : descriptor.constraints()) {
                sb.append("- ").append(constraint.name());
                if (constraint.description() != null) {sb.append(": ").append(constraint.description());}
                sb.append("\n");
            }
        }
        return sb.length() > 0 ? sb.toString() : "You are a helpful assistant.";
    }

    @SuppressWarnings("unchecked")
    private io.casehub.platform.api.model.ModelQuery buildModelQuery(Map<String, Object> map) {
        var builder = io.casehub.platform.api.model.ModelQuery.builder();
        if (map.containsKey("vendor")) {builder.vendor((String) map.get("vendor"));}
        if (map.containsKey("family")) {builder.family((String) map.get("family"));}
        if (map.containsKey("tier")) {
            builder.tier(io.casehub.platform.api.model.ModelTier.valueOf(
                    ((String) map.get("tier")).toUpperCase()));
        }
        if (map.containsKey("capabilities")) {
            builder.requiredCapabilities(new java.util.LinkedHashSet<>((List<String>) map.get("capabilities")));
        }
        if (map.containsKey("locality")) {
            builder.locality(io.casehub.platform.api.model.ModelLocality.valueOf(
                    ((String) map.get("locality")).toUpperCase()));
        }
        if (map.containsKey("max-cost-tier")) {
            builder.maxCostTier(io.casehub.platform.api.model.CostTier.valueOf(
                    ((String) map.get("max-cost-tier")).toUpperCase()));
        }
        if (map.containsKey("min-context-window")) {
            builder.minContextWindow(((Number) map.get("min-context-window")).intValue());
        }
        if (map.containsKey("prefer-vendor")) {builder.preferVendor((String) map.get("prefer-vendor"));}
        if (map.containsKey("backend")) {builder.backendKey((String) map.get("backend"));}
        return builder.build();
    }


}
