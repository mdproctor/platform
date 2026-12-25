package io.casehub.platform.agent.guardrail;

import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;

import java.util.List;

public class InputGuardrailChatModel implements ChatModel {

    private final ChatModel delegate;
    private final List<InputGuardrail> guardrails;

    public InputGuardrailChatModel(ChatModel delegate, List<InputGuardrail> guardrails) {
        this.delegate = delegate;
        this.guardrails = List.copyOf(guardrails);
    }

    @Override
    public ChatResponse chat(ChatRequest request) {
        if (!guardrails.isEmpty()) {
            GuardrailContext context = extractContext(request);
            for (InputGuardrail g : guardrails) {
                GuardrailResult result = g.validate(context);
                if (result instanceof GuardrailResult.Fail f) {
                    throw new GuardrailException(f.reason());
                }
                if (result instanceof GuardrailResult.Reprompt r) {
                    throw new GuardrailException("Input reprompt not supported: " + r.repromptMessage());
                }
            }
        }
        return delegate.chat(request);
    }

    static GuardrailContext extractContext(ChatRequest request) {
        String systemPrompt = null;
        String userPrompt   = null;
        for (ChatMessage msg : request.messages()) {
            if (msg instanceof SystemMessage sm) {systemPrompt = sm.text();}
            if (msg instanceof UserMessage um) {userPrompt = um.singleText();}
        }
        String                                   model          = request.parameters() != null ? request.parameters().modelName() : null;
        io.casehub.platform.agent.ResponseFormat responseFormat = null;
        if (request.parameters() != null && request.parameters().responseFormat() != null) {
            var rf = request.parameters().responseFormat();
            if (rf.type() == dev.langchain4j.model.chat.request.ResponseFormatType.JSON) {
                responseFormat = io.casehub.platform.agent.ResponseFormat.jsonAny();
            }
        }
        return new GuardrailContext(systemPrompt, userPrompt, model, responseFormat);
    }
}
