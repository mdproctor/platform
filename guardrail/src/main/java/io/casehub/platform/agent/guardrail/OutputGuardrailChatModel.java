package io.casehub.platform.agent.guardrail;

import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;

import java.util.List;

public class OutputGuardrailChatModel implements ChatModel {

    private final ChatModel delegate;
    private final List<OutputGuardrail> guardrails;
    private final int maxReprompts;

    public OutputGuardrailChatModel(ChatModel delegate, List<OutputGuardrail> guardrails, int maxReprompts) {
        this.delegate = delegate;
        this.guardrails = List.copyOf(guardrails);
        this.maxReprompts = maxReprompts;
    }

    @Override
    public ChatResponse chat(ChatRequest request) {
        if (guardrails.isEmpty()) {
            return delegate.chat(request);
        }
        return chatWithValidation(request, maxReprompts);
    }

    private ChatResponse chatWithValidation(ChatRequest request, int remaining) {
        ChatResponse response = delegate.chat(request);
        String text = response.aiMessage() != null ? response.aiMessage().text() : "";
        GuardrailContext context = InputGuardrailChatModel.extractContext(request);

        for (OutputGuardrail g : guardrails) {
            GuardrailResult result = g.validate(text, context);
            switch (result) {
                case GuardrailResult.Pass p -> {}
                case GuardrailResult.Fail f -> throw new GuardrailException(f.reason());
                case GuardrailResult.Reprompt r -> {
                    if (remaining <= 0) {
                        throw new GuardrailException("Max reprompts exceeded: " + r.repromptMessage());
                    }
                    ChatRequest reprompted = ChatRequest.builder()
                            .messages(UserMessage.from(r.repromptMessage()))
                            .parameters(request.parameters())
                            .build();
                    return chatWithValidation(reprompted, remaining - 1);
                }
            }
        }
        return response;
    }
}
