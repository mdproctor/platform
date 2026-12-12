package io.casehub.platform.nlp.intent;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import io.casehub.platform.api.nlp.AtomicIntent;
import io.casehub.platform.api.nlp.ConfidenceScore;
import io.casehub.platform.api.nlp.IntentNormaliser;
import io.casehub.platform.api.nlp.IntentResolution;
import io.casehub.platform.api.nlp.ToolMapping;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class ReflexChatModelTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void autoExecuteResolutionSynthesizesToolCall() throws JsonProcessingException {
        IntentNormaliser normaliser = (text, ns) ->
                new IntentResolution.Resolved(
                        new AtomicIntent("check-balance", ns, Set.of()),
                        ConfidenceScore.of(0.98),
                        Map.of("accountId", "123"));

        var toolMappings = new InMemoryToolMappingRegistry();
        toolMappings.register(new ToolMapping("check-balance", "household:finance",
                "get_balance", Map.of()));

        var evaluator = new ReflexEvaluator(normaliser, toolMappings,
                new ReflexEvaluatorTest.SimpleIntentRegistry());

        ChatModel delegate = new ChatModel() {
            @Override public ChatResponse doChat(ChatRequest r) {
                throw new AssertionError("should not reach delegate");
            }
        };

        var reflex = new ReflexChatModel(delegate, evaluator,
                List.of("household:finance"));

        var request = ChatRequest.builder()
                .messages(UserMessage.from("check balance"))
                .toolSpecifications(ToolSpecification.builder()
                        .name("get_balance")
                        .description("Get account balance")
                        .build())
                .build();

        ChatResponse response = reflex.doChat(request);

        assertThat(response.aiMessage().hasToolExecutionRequests()).isTrue();
        ToolExecutionRequest toolRequest = response.aiMessage().toolExecutionRequests().get(0);
        assertThat(toolRequest.name()).isEqualTo("get_balance");

        Map<String, String> args = objectMapper.readValue(toolRequest.arguments(),
                objectMapper.getTypeFactory().constructMapType(Map.class, String.class, String.class));
        assertThat(args).containsEntry("accountId", "123");
    }

    @Test
    void unresolvedFallsThroughToDelegate() {
        IntentNormaliser normaliser = (text, ns) ->
                new IntentResolution.Unresolved(text);

        ChatModel delegate = new ChatModel() {
            @Override public ChatResponse doChat(ChatRequest r) {
                return ChatResponse.builder()
                        .aiMessage(AiMessage.from("I can help with that"))
                        .build();
            }
        };

        var evaluator = new ReflexEvaluator(normaliser,
                new InMemoryToolMappingRegistry(),
                new ReflexEvaluatorTest.SimpleIntentRegistry());

        var reflex = new ReflexChatModel(delegate, evaluator, List.of("ns"));

        var request = ChatRequest.builder()
                .messages(UserMessage.from("what is the weather"))
                .build();

        ChatResponse response = reflex.doChat(request);

        assertThat(response.aiMessage().text()).isEqualTo("I can help with that");
    }

    @Test
    void confirmBandFallsThroughToDelegate() {
        IntentNormaliser normaliser = (text, ns) ->
                new IntentResolution.Resolved(
                        new AtomicIntent("transfer", ns, Set.of()),
                        ConfidenceScore.of(0.88),
                        Map.of());

        ChatModel delegate = new ChatModel() {
            @Override public ChatResponse doChat(ChatRequest r) {
                return ChatResponse.builder()
                        .aiMessage(AiMessage.from("delegated"))
                        .build();
            }
        };

        var evaluator = new ReflexEvaluator(normaliser,
                new InMemoryToolMappingRegistry(),
                new ReflexEvaluatorTest.SimpleIntentRegistry());

        var reflex = new ReflexChatModel(delegate, evaluator, List.of("ns"));

        var request = ChatRequest.builder()
                .messages(UserMessage.from("transfer funds"))
                .build();

        ChatResponse response = reflex.doChat(request);

        assertThat(response.aiMessage().text()).isEqualTo("delegated");
    }

    @Test
    void noToolMappingFallsThroughToDelegate() {
        IntentNormaliser normaliser = (text, ns) ->
                new IntentResolution.Resolved(
                        new AtomicIntent("unknown-intent", ns, Set.of()),
                        ConfidenceScore.of(0.98),
                        Map.of());

        ChatModel delegate = new ChatModel() {
            @Override public ChatResponse doChat(ChatRequest r) {
                return ChatResponse.builder()
                        .aiMessage(AiMessage.from("delegated"))
                        .build();
            }
        };

        var evaluator = new ReflexEvaluator(normaliser,
                new InMemoryToolMappingRegistry(),
                new ReflexEvaluatorTest.SimpleIntentRegistry());

        var reflex = new ReflexChatModel(delegate, evaluator, List.of("ns"));

        var request = ChatRequest.builder()
                .messages(UserMessage.from("do something"))
                .build();

        ChatResponse response = reflex.doChat(request);

        assertThat(response.aiMessage().text()).isEqualTo("delegated");
    }

    @Test
    void toolNotInSpecificationsFallsThroughToDelegate() {
        IntentNormaliser normaliser = (text, ns) ->
                new IntentResolution.Resolved(
                        new AtomicIntent("check-balance", ns, Set.of()),
                        ConfidenceScore.of(0.98),
                        Map.of());

        var toolMappings = new InMemoryToolMappingRegistry();
        toolMappings.register(new ToolMapping("check-balance", "ns",
                "get_balance", Map.of()));

        ChatModel delegate = new ChatModel() {
            @Override public ChatResponse doChat(ChatRequest r) {
                return ChatResponse.builder()
                        .aiMessage(AiMessage.from("delegated"))
                        .build();
            }
        };

        var evaluator = new ReflexEvaluator(normaliser, toolMappings,
                new ReflexEvaluatorTest.SimpleIntentRegistry());

        var reflex = new ReflexChatModel(delegate, evaluator, List.of("ns"));

        var request = ChatRequest.builder()
                .messages(UserMessage.from("check balance"))
                .toolSpecifications(ToolSpecification.builder()
                        .name("different_tool")
                        .description("Not the right tool")
                        .build())
                .build();

        ChatResponse response = reflex.doChat(request);

        assertThat(response.aiMessage().text()).isEqualTo("delegated");
    }
}
