package io.casehub.platform.agent.guardrail;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class InputGuardrailChatModelTest {

    private static final ChatResponse OK = ChatResponse.builder()
            .aiMessage(AiMessage.from("ok")).build();

    @Test
    void passesWhenGuardrailAccepts() {
        ChatModel delegate = mock(ChatModel.class);
        when(delegate.chat(any(ChatRequest.class))).thenReturn(OK);
        InputGuardrail guardrail = ctx -> new GuardrailResult.Pass();

        var model = new InputGuardrailChatModel(delegate, List.of(guardrail));
        ChatRequest request = ChatRequest.builder()
                .messages(SystemMessage.from("sys"), UserMessage.from("hello"))
                .build();

        ChatResponse response = model.chat(request);
        assertEquals("ok", response.aiMessage().text());
        verify(delegate).chat(request);
    }

    @Test
    void throwsWhenGuardrailFails() {
        ChatModel delegate = mock(ChatModel.class);
        InputGuardrail guardrail = ctx -> new GuardrailResult.Fail("blocked");

        var model = new InputGuardrailChatModel(delegate, List.of(guardrail));
        ChatRequest request = ChatRequest.builder()
                .messages(UserMessage.from("bad input"))
                .build();

        assertThrows(GuardrailException.class, () -> model.chat(request));
        verifyNoInteractions(delegate);
    }

    @Test
    void delegatesWithEmptyGuardrailList() {
        ChatModel delegate = mock(ChatModel.class);
        when(delegate.chat(any(ChatRequest.class))).thenReturn(OK);

        var model = new InputGuardrailChatModel(delegate, List.of());
        ChatRequest request = ChatRequest.builder()
                .messages(UserMessage.from("hello"))
                .build();

        model.chat(request);
        verify(delegate).chat(request);
    }

    @Test
    void extractContextParsesMessages() {
        ChatRequest request = ChatRequest.builder()
                .messages(SystemMessage.from("sys prompt"), UserMessage.from("user prompt"))
                .build();

        GuardrailContext ctx = InputGuardrailChatModel.extractContext(request);
        assertEquals("sys prompt", ctx.systemPrompt());
        assertEquals("user prompt", ctx.userPrompt());
    }
}
