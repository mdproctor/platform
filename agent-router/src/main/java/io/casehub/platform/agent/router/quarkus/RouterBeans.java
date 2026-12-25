package io.casehub.platform.agent.router.quarkus;

import dev.langchain4j.model.chat.ChatModel;
import io.casehub.platform.agent.BackendInstanceRegistry;
import io.casehub.platform.agent.config.AgentManifestResult;
import io.casehub.platform.agent.router.ChatModelBackend;
import io.casehub.platform.agent.router.RoutingAgentProvider;
import io.casehub.platform.agent.router.RoutingChatModel;
import io.casehub.platform.agent.router.config.RoutingAgentConfig;
import io.casehub.platform.api.model.ModelRegistry;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Any;
import jakarta.enterprise.inject.Instance;
import jakarta.enterprise.inject.Produces;
import jakarta.inject.Inject;

@ApplicationScoped
public class RouterBeans {

    @Inject
    BackendInstanceRegistry                                          registry;
    @Inject
    ModelRegistry                                                    modelRegistry;
    @Inject
    @Any
    Instance<AgentManifestResult>                                    manifestResult;
    @Inject
    @Any
    Instance<io.casehub.platform.agent.session.SessionPoolRegistry>  poolRegistryInstance;
    @Inject
    @Any
    Instance<io.casehub.platform.api.model.ModelAvailabilityFilter>  availabilityFilterInstance;
    @Inject
    @Any
    Instance<ChatModelBackend>                                       chatModelBackends;
    @Inject
    @Any
    Instance<io.casehub.platform.agent.router.EmbeddingModelBackend> embeddingModelBackends;
    @Inject
    @Any
    Instance<io.casehub.platform.agent.guardrail.InputGuardrail>     inputGuardrails;
    @Inject
    @Any
    Instance<io.casehub.platform.agent.guardrail.OutputGuardrail>    outputGuardrails;
    @Inject
    @Any
    Instance<io.casehub.platform.agent.gate.AgentGateProperties>     gatePropertiesInstance;
    @Inject
    @Any
    Instance<io.casehub.platform.nlp.intent.ReflexEvaluator>         reflexEvaluatorInstance;
    @Inject
    @Any
    Instance<io.casehub.platform.nlp.intent.ReflexConfig>            reflexConfigInstance;

    @org.eclipse.microprofile.config.inject.ConfigProperty(
            name = "casehub.guardrail.output.max-reprompts", defaultValue = "3")
    int maxReprompts;

    @Produces
    @ApplicationScoped
    @io.quarkus.arc.DefaultBean
    public io.casehub.platform.agent.router.InMemoryBackendInstanceRegistry backendInstanceRegistry() {
        return new io.casehub.platform.agent.router.InMemoryBackendInstanceRegistry();
    }

    @Produces
    @ApplicationScoped
    public RoutingAgentProvider routingAgentProvider(RoutingAgentConfig config) {
        var manifest = manifestResult.isResolvable()
                       ? java.util.Optional.of(manifestResult.get())
                       : java.util.Optional.<AgentManifestResult>empty();
        var availabilityFilter = availabilityFilterInstance.isResolvable()
                                 ? availabilityFilterInstance.get() : null;
        var poolRegistry = poolRegistryInstance.isResolvable()
                           ? poolRegistryInstance.get() : null;
        return RoutingAgentProvider.create(registry, config.defaultBackend(),
                                           modelRegistry, manifest, availabilityFilter, poolRegistry);
    }

    @Produces
    @ApplicationScoped
    @io.quarkus.arc.DefaultBean
    public ChatModel routingChatModel(RoutingAgentConfig config,
                                      @org.eclipse.microprofile.config.inject.ConfigProperty(
                                              name = "casehub.platform.agent.chat-timeout",
                                              defaultValue = "PT2M") String chatTimeout) {
        java.util.Map<String, ChatModel> backendMap = new java.util.LinkedHashMap<>();
        chatModelBackends.forEach(b -> backendMap.put(b.key(), b.chatModel()));

        var aliases     = manifestResult.isResolvable() ? manifestResult.get().aliases() : java.util.Map.<String, io.casehub.platform.api.model.ModelChain>of();
        var availFilter = availabilityFilterInstance.isResolvable() ? availabilityFilterInstance.get() : null;

        ChatModel chain = new RoutingChatModel(backendMap, modelRegistry, config.defaultBackend(), null, aliases, availFilter);
        chain = new io.casehub.platform.agent.router.ObservingChatModel(chain);
        chain = new io.casehub.platform.agent.router.TimeoutChatModel(chain, java.time.Duration.parse(chatTimeout));

        if (gatePropertiesInstance.isResolvable()) {
            chain = new io.casehub.platform.agent.gate.GatedChatModel(chain, gatePropertiesInstance.get());
        }

        java.util.List<io.casehub.platform.agent.guardrail.OutputGuardrail> outputList = new java.util.ArrayList<>();
        outputGuardrails.forEach(outputList::add);
        if (!outputList.isEmpty()) {
            chain = new io.casehub.platform.agent.guardrail.OutputGuardrailChatModel(chain, outputList, maxReprompts);
        }

        if (reflexEvaluatorInstance.isResolvable() && reflexConfigInstance.isResolvable()) {
            var namespaces = reflexConfigInstance.get().namespaces().orElse(java.util.List.of());
            if (!namespaces.isEmpty()) {
                chain = new io.casehub.platform.nlp.intent.ReflexChatModel(chain, reflexEvaluatorInstance.get(), namespaces);
            }
        }

        java.util.List<io.casehub.platform.agent.guardrail.InputGuardrail> inputList = new java.util.ArrayList<>();
        inputGuardrails.forEach(inputList::add);
        if (!inputList.isEmpty()) {
            chain = new io.casehub.platform.agent.guardrail.InputGuardrailChatModel(chain, inputList);
        }

        return chain;
    }

    @Produces
    @ApplicationScoped
    @io.quarkus.arc.DefaultBean
    public dev.langchain4j.model.embedding.EmbeddingModel routingEmbeddingModel(
            RoutingAgentConfig config) {
        java.util.List<io.casehub.platform.agent.router.EmbeddingModelBackend> backendList = new java.util.ArrayList<>();
        embeddingModelBackends.forEach(backendList::add);
        return new io.casehub.platform.agent.router.RoutingEmbeddingModel(
                backendList, modelRegistry, config.defaultBackend());
    }
}
