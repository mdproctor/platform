package io.casehub.platform.agent.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.casehub.platform.agent.AgentResolver;
import io.casehub.schema.generator.PlatformSchemaGenerator;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;

import java.lang.reflect.Constructor;

@ApplicationScoped
public class AgentServiceBeans {

    private dev.langchain4j.model.chat.ChatModel chatModel;
    private AgentResolver agentResolver;
    private PlatformSchemaGenerator schemaGenerator;
    private ObjectMapper objectMapper;

    /** Required by CDI for the client proxy of this normal-scoped bean. */
    protected AgentServiceBeans() {}

    @Inject
    public AgentServiceBeans(dev.langchain4j.model.chat.ChatModel chatModel, AgentResolver agentResolver,
                             Instance<ObjectMapper> objectMapperInstance) {
        this(chatModel, agentResolver,
             objectMapperInstance.isResolvable() ? objectMapperInstance.get() : null);
    }

    public AgentServiceBeans(dev.langchain4j.model.chat.ChatModel chatModel, AgentResolver agentResolver) {
        this(chatModel, agentResolver, (ObjectMapper) null);
    }

    public AgentServiceBeans(dev.langchain4j.model.chat.ChatModel chatModel, AgentResolver agentResolver, ObjectMapper objectMapper) {
        this.chatModel       = chatModel;
        this.agentResolver   = agentResolver;
        this.objectMapper    = objectMapper != null ? objectMapper : defaultObjectMapper();
        this.schemaGenerator = new PlatformSchemaGenerator();
    }

    public <T> T createProxy(Class<T> serviceInterface) {
        String proxyClassName = serviceInterface.getName() + "Proxy";
        try {
            @SuppressWarnings("unchecked")
            Class<T> proxyClass = (Class<T>) serviceInterface.getClassLoader().loadClass(proxyClassName);
            Constructor<T> constructor = proxyClass.getConstructor(
                    dev.langchain4j.model.chat.ChatModel.class, AgentResolver.class, PlatformSchemaGenerator.class, ObjectMapper.class);
            return constructor.newInstance(chatModel, agentResolver, schemaGenerator, objectMapper);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(
                    "Failed to create proxy for @AgentService interface " + serviceInterface.getName()
                    + ". Ensure agent-service-generator is on the annotation processor path.", e);
        }
    }

    private static ObjectMapper defaultObjectMapper() {
        return new ObjectMapper().findAndRegisterModules();
    }
}
