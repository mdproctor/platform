package io.casehub.platform.authn;

import io.casehub.platform.api.authn.CreateCredentialRequest;
import io.casehub.platform.api.authn.CredentialResponse;
import io.casehub.platform.api.authn.StaticCredentialRecord;
import io.casehub.platform.api.authn.StaticCredentialStore;
import io.casehub.platform.api.mcp.ContextParam;
import io.casehub.platform.api.mcp.HttpMethod;
import io.casehub.platform.api.mcp.McpDomain;
import io.casehub.platform.api.mcp.PathParam;
import io.casehub.platform.api.mcp.PlatformMutation;
import io.casehub.platform.api.mcp.PlatformQuery;
import io.casehub.platform.api.mcp.RestMethod;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;

@McpDomain("credentials")
public class StaticCredentialEndpointCore {

    private static final int CREDENTIAL_BYTES = 32;

    private final StaticCredentialStore credentialStore;
    private final SecureRandom secureRandom;

    public StaticCredentialEndpointCore(StaticCredentialStore credentialStore) {
        this(credentialStore, new SecureRandom());
    }

    public StaticCredentialEndpointCore(StaticCredentialStore credentialStore,
                                         SecureRandom secureRandom) {
        this.credentialStore = credentialStore;
        this.secureRandom = secureRandom;
    }

    @PlatformQuery("List all static credentials for the current user")
    public List<CredentialResponse> listCredentials(
            @ContextParam("actorId") String actorId,
            @ContextParam("tenancyId") String tenancyId) {
        return credentialStore.findAll(actorId, tenancyId).stream()
                .map(CredentialResponse::masked)
                .toList();
    }

    @PlatformMutation("Create a new static credential")
    public CredentialResponse createCredential(
            CreateCredentialRequest request,
            @ContextParam("actorId") String actorId,
            @ContextParam("tenancyId") String tenancyId) {
        var     now           = Instant.now();
        var     rawCredential = generateCredential();
        var     credName      = request.name() != null && !request.name().isBlank() ? request.name() : "default";
        boolean isFirst       = credentialStore.findAllForProvider(actorId, request.provider(), tenancyId).isEmpty();
        var record = new StaticCredentialRecord(
                actorId, tenancyId, request.provider(),
                rawCredential, request.type(), now, now,
                null, request.expiresAt(), credName, isFirst);
        credentialStore.store(record);
        return CredentialResponse.fromRecord(record);
    }

    @PlatformMutation("Rotate a static credential — issues new value, grace-periods old")
    public CredentialResponse rotateCredential(
            @PathParam String provider,
            @ContextParam("actorId") String actorId,
            @ContextParam("tenancyId") String tenancyId) {
        var rawCredential = generateCredential();
        var rotated       = credentialStore.rotate(actorId, provider, tenancyId, rawCredential);
        return new CredentialResponse(rotated.provider(), rotated.type(), rotated.state(),
                                      rawCredential, rotated.createdAt(), rotated.expiresAt(),
                                      rotated.name(), rotated.isDefault());
    }

    @PlatformMutation("Revoke a static credential immediately")
    @RestMethod(HttpMethod.DELETE)
    public void revokeCredential(
            @PathParam String provider,
            @ContextParam("actorId") String actorId,
            @ContextParam("tenancyId") String tenancyId) {
        credentialStore.revoke(actorId, provider, tenancyId);
    }

    @PlatformMutation("Rotate a named static credential — issues new value, grace-periods old")
    public CredentialResponse rotateCredentialByName(
            @PathParam String provider,
            @PathParam String name,
            @ContextParam("actorId") String actorId,
            @ContextParam("tenancyId") String tenancyId) {
        var rawCredential = generateCredential();
        var rotated       = credentialStore.rotateByName(actorId, provider, tenancyId, name, rawCredential);
        return new CredentialResponse(rotated.provider(), rotated.type(), rotated.state(),
                                      rawCredential, rotated.createdAt(), rotated.expiresAt(),
                                      rotated.name(), rotated.isDefault());
    }

    @PlatformMutation("Revoke a named static credential immediately")
    @RestMethod(HttpMethod.DELETE)
    public void revokeCredentialByName(
            @PathParam String provider,
            @PathParam String name,
            @ContextParam("actorId") String actorId,
            @ContextParam("tenancyId") String tenancyId) {
        credentialStore.revokeByName(actorId, provider, tenancyId, name);
    }


    private String generateCredential() {
        byte[] bytes = new byte[CREDENTIAL_BYTES];
        secureRandom.nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }
}
