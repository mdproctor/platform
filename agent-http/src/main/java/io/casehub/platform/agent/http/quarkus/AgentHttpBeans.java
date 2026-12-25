package io.casehub.platform.agent.http.quarkus;

import io.casehub.platform.agent.AgentResolver;
import io.casehub.platform.agent.BackendInstanceRegistry;
import io.casehub.platform.agent.SessionRegistry;
import io.casehub.platform.agent.http.AgentHttpService;
import io.casehub.platform.agent.http.HttpSessionManager;
import io.casehub.platform.api.model.ModelRegistry;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.enterprise.inject.Produces;

public class AgentHttpBeans {

    @Produces
    @ApplicationScoped
    public AgentHttpService agentHttpService(
            dev.langchain4j.model.chat.ChatModel chatModel,
            Instance<AgentResolver> agentResolver,
            Instance<SessionRegistry> sessionRegistry,
            Instance<BackendInstanceRegistry> backendRegistry,
            Instance<ModelRegistry> modelRegistry) {
        HttpSessionManager sessionManager = sessionRegistry.isResolvable()
                                            ? new HttpSessionManager(sessionRegistry.get())
                                            : null;
        return new AgentHttpService(
                chatModel,
                agentResolver.isResolvable() ? agentResolver.get() : null,
                sessionManager,
                backendRegistry.isResolvable() ? backendRegistry.get() : null,
                modelRegistry.isResolvable() ? modelRegistry.get() : null);
    }
}
