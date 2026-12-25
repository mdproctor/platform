package io.casehub.platform.agent.router.spring;

import dev.langchain4j.model.chat.ChatModel;
import io.casehub.platform.agent.router.ChatModelBackend;
import io.casehub.platform.agent.router.RoutingChatModel;
import io.casehub.platform.api.model.ModelRegistry;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

import java.util.List;

@AutoConfiguration
@ConditionalOnClass(RoutingChatModel.class)
@ConditionalOnBean(ModelRegistry.class)
public class ChatModelRouterManualConfig {

    @Bean
    @ConditionalOnMissingBean(ChatModel.class)
    public ChatModel routingChatModel(
            List<ChatModelBackend> backends,
            ModelRegistry modelRegistry,
            @Value("${casehub.platform.agent.default-backend:claude}") String defaultBackend,
            @Value("${casehub.platform.agent.chat-timeout:PT2M}") String chatTimeout,
            @Value("${casehub.guardrail.output.max-reprompts:3}") int maxReprompts,
            @org.springframework.beans.factory.annotation.Autowired(required = false) io.casehub.platform.agent.gate.AgentGateProperties gateProperties,
            @org.springframework.beans.factory.annotation.Autowired(required = false) List<io.casehub.platform.agent.guardrail.InputGuardrail> inputGuardrails,
            @org.springframework.beans.factory.annotation.Autowired(required = false) List<io.casehub.platform.agent.guardrail.OutputGuardrail> outputGuardrails,
            @org.springframework.beans.factory.annotation.Autowired(required = false) io.casehub.platform.nlp.intent.ReflexEvaluator reflexEvaluator,
            @org.springframework.beans.factory.annotation.Autowired(required = false) io.casehub.platform.nlp.intent.ReflexConfig reflexConfig) {

        java.util.Map<String, ChatModel> backendMap = new java.util.LinkedHashMap<>();
        backends.forEach(b -> backendMap.put(b.key(), b.chatModel()));

        ChatModel chain = new RoutingChatModel(backendMap, modelRegistry, defaultBackend, null);
        chain = new io.casehub.platform.agent.router.ObservingChatModel(chain);
        chain = new io.casehub.platform.agent.router.TimeoutChatModel(chain, java.time.Duration.parse(chatTimeout));

        if (gateProperties != null) {
            chain = new io.casehub.platform.agent.gate.GatedChatModel(chain, gateProperties);
        }

        if (outputGuardrails != null && !outputGuardrails.isEmpty()) {
            chain = new io.casehub.platform.agent.guardrail.OutputGuardrailChatModel(chain, outputGuardrails, maxReprompts);
        }

        if (reflexEvaluator != null && reflexConfig != null) {
            var namespaces = reflexConfig.namespaces().orElse(java.util.List.of());
            if (!namespaces.isEmpty()) {
                chain = new io.casehub.platform.nlp.intent.ReflexChatModel(chain, reflexEvaluator, namespaces);
            }
        }

        if (inputGuardrails != null && !inputGuardrails.isEmpty()) {
            chain = new io.casehub.platform.agent.guardrail.InputGuardrailChatModel(chain, inputGuardrails);
        }

        return chain;
    }
}
