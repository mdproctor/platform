package io.casehub.platform.agent.simulation;

import io.casehub.platform.agent.AgentEvent;
import io.casehub.platform.simulation.CorpusSeed;

import java.util.List;
import java.util.function.Function;

public final class AgentCorpus {

    private AgentCorpus() {}

    public static CorpusSeed<AgentSimulationInput, List<AgentEvent>> invoke(String tenancyId) {
        return new CorpusSeed<AgentSimulationInput, List<AgentEvent>>("agent-provider.invoke", tenancyId)
                .withKeyExtractor(SimulatedAgentBackend.defaultKeyExtractor());
    }

    public static AgentSimulationInput input(String systemPrompt, String userPrompt) {
        return new AgentSimulationInput(systemPrompt, userPrompt, null);
    }

    public static List<AgentEvent> textResponse(String text) {
        return List.of(new AgentEvent.TextDelta(text));
    }

    public static Function<String, String> llmFunction(dev.langchain4j.model.chat.ChatModel chatModel) {
        return prompt -> {
            var messages = java.util.List.<dev.langchain4j.data.message.ChatMessage>of(
                    dev.langchain4j.data.message.SystemMessage.from("You are a test data generator."),
                    dev.langchain4j.data.message.UserMessage.from(prompt));
            var request  = dev.langchain4j.model.chat.request.ChatRequest.builder().messages(messages).build();
            var response = chatModel.chat(request);
            return response.aiMessage() != null ? response.aiMessage().text() : "";
        };
    }
}
