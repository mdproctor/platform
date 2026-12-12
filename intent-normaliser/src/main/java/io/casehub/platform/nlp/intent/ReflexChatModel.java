package io.casehub.platform.nlp.intent;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

public class ReflexChatModel implements ChatModel {

    private final ChatModel delegate;
    private final ReflexEvaluator evaluator;
    private final List<String> namespaces;
    private final ObjectMapper objectMapper;

    public ReflexChatModel(ChatModel delegate,
                           ReflexEvaluator evaluator,
                           List<String> namespaces) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
        this.evaluator = Objects.requireNonNull(evaluator, "evaluator");
        this.namespaces = List.copyOf(Objects.requireNonNull(namespaces, "namespaces"));
        this.objectMapper = new ObjectMapper();
    }

    @Override
    public ChatResponse doChat(ChatRequest chatRequest) {
        String userText = extractUserText(chatRequest.messages());
        if (userText == null) {
            return delegate.doChat(chatRequest);
        }

        ReflexDecision decision = evaluator.evaluate(userText, namespaces);

        if (decision instanceof ReflexDecision.Execute exec) {
            Set<String> availableToolNames = availableToolNames(chatRequest);
            if (availableToolNames.contains(exec.toolMapping().toolName())) {
                return synthesizeToolCall(exec.toolMapping(), exec.resolved().extractedFields());
            }
        }

        return delegate.doChat(chatRequest);
    }

    private String extractUserText(List<ChatMessage> messages) {
        for (int i = messages.size() - 1; i >= 0; i--) {
            if (messages.get(i) instanceof UserMessage userMessage) {
                return userMessage.singleText();
            }
        }
        return null;
    }

    private Set<String> availableToolNames(ChatRequest request) {
        List<ToolSpecification> specs = request.toolSpecifications();
        if (specs == null || specs.isEmpty()) return Set.of();
        return specs.stream()
                .map(ToolSpecification::name)
                .collect(Collectors.toUnmodifiableSet());
    }

    private ChatResponse synthesizeToolCall(io.casehub.platform.api.nlp.ToolMapping mapping,
                                             Map<String, String> extractedFields) {
        Map<String, String> mappedArgs = mapping.mapFields(extractedFields);
        String argsJson;
        try {
            argsJson = objectMapper.writeValueAsString(mappedArgs);
        } catch (JsonProcessingException e) {
            argsJson = "{}";
        }

        ToolExecutionRequest toolRequest = ToolExecutionRequest.builder()
                .id(UUID.randomUUID().toString())
                .name(mapping.toolName())
                .arguments(argsJson)
                .build();

        return ChatResponse.builder()
                .aiMessage(AiMessage.from(toolRequest))
                .build();
    }
}
