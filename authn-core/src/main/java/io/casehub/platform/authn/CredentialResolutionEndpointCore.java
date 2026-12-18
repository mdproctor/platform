package io.casehub.platform.authn;

import io.casehub.platform.api.credentials.AgentCredentialResolver;
import io.casehub.platform.api.credentials.CredentialAvailability;
import io.casehub.platform.api.credentials.CredentialResolutionResult;
import io.casehub.platform.api.mcp.ContextParam;
import io.casehub.platform.api.mcp.McpDomain;
import io.casehub.platform.api.mcp.PathParam;
import io.casehub.platform.api.mcp.PlatformQuery;

import java.util.List;

@McpDomain("credential-resolution")
public class CredentialResolutionEndpointCore {

    private final AgentCredentialResolver resolver;

    public CredentialResolutionEndpointCore(AgentCredentialResolver resolver) {
        this.resolver = resolver;
    }

    @PlatformQuery("Resolve the best available credential for a provider")
    public CredentialResolutionResult resolve(
            @PathParam String provider,
            @ContextParam("actorId") String actorId,
            @ContextParam("tenancyId") String tenancyId,
            String credentialName) {
        if (credentialName != null && !credentialName.isBlank()) {
            return resolver.resolve(provider, actorId, tenancyId, credentialName);
        }
        return resolver.resolve(provider, actorId, tenancyId);
    }

    @PlatformQuery("List all providers with available credentials")
    public List<CredentialAvailability> listAvailable(
            @ContextParam("actorId") String actorId,
            @ContextParam("tenancyId") String tenancyId) {
        return resolver.listAvailable(actorId, tenancyId);
    }
}
