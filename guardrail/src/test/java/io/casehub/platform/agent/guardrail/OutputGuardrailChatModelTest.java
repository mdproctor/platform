package io.casehub.platform.agent.guardrail;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class OutputGuardrailChatModelTest {

    @Test
    void passesWhenOutputValid() {
        ChatModel delegate = mock(ChatModel.class);
        when(delegate.chat(any(ChatRequest.class))).thenReturn(
                ChatResponse.builder().aiMessage(AiMessage.from("good output")).build());

        OutputGuardrail guardrail = (response, ctx) -> new GuardrailResult.Pass();
        var model = new OutputGuardrailChatModel(delegate, List.of(guardrail), 3);

        ChatRequest request = ChatRequest.builder()
                .messages(UserMessage.from("hello")).build();
        ChatResponse response = model.chat(request);

        assertEquals("good output", response.aiMessage().text());
    }

    @Test
    void throwsOnFail() {
        ChatModel delegate = mock(ChatModel.class);
        when(delegate.chat(any(ChatRequest.class))).thenReturn(
                ChatResponse.builder().aiMessage(AiMessage.from("bad")).build());

        OutputGuardrail guardrail = (response, ctx) -> new GuardrailResult.Fail("toxic");
        var model = new OutputGuardrailChatModel(delegate, List.of(guardrail), 3);

        ChatRequest request = ChatRequest.builder()
                .messages(UserMessage.from("hello")).build();
        assertThrows(GuardrailException.class, () -> model.chat(request));
    }

    @Test
    void repromptRetries() {
        ChatModel delegate = mock(ChatModel.class);
        when(delegate.chat(any(ChatRequest.class)))
                .thenReturn(ChatResponse.builder().aiMessage(AiMessage.from("bad")).build())
                .thenReturn(ChatResponse.builder().aiMessage(AiMessage.from("good")).build());

        OutputGuardrail guardrail = (response, ctx) -> {
            if ("bad".equals(response)) return new GuardrailResult.Reprompt("try again");
            return new GuardrailResult.Pass();
        };
        var model = new OutputGuardrailChatModel(delegate, List.of(guardrail), 3);

        ChatRequest request = ChatRequest.builder()
                .messages(UserMessage.from("hello")).build();
        ChatResponse response = model.chat(request);

        assertEquals("good", response.aiMessage().text());
        verify(delegate, times(2)).chat(any(ChatRequest.class));
    }

    @Test
    void repromptExhaustedThrows() {
        ChatModel delegate = mock(ChatModel.class);
        when(delegate.chat(any(ChatRequest.class))).thenReturn(
                ChatResponse.builder().aiMessage(AiMessage.from("bad")).build());

        OutputGuardrail guardrail = (response, ctx) -> new GuardrailResult.Reprompt("try again");
        var model = new OutputGuardrailChatModel(delegate, List.of(guardrail), 1);

        ChatRequest request = ChatRequest.builder()
                .messages(UserMessage.from("hello")).build();
        assertThrows(GuardrailException.class, () -> model.chat(request));
    }

    @Test
    void delegatesWithEmptyGuardrails() {
        ChatModel delegate = mock(ChatModel.class);
        when(delegate.chat(any(ChatRequest.class))).thenReturn(
                ChatResponse.builder().aiMessage(AiMessage.from("ok")).build());

        var model = new OutputGuardrailChatModel(delegate, List.of(), 3);
        ChatRequest request = ChatRequest.builder()
                .messages(UserMessage.from("hello")).build();

        ChatResponse response = model.chat(request);
        assertEquals("ok", response.aiMessage().text());
    }
}
