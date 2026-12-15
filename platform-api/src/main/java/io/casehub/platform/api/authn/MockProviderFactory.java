package io.casehub.platform.api.authn;

import java.util.Optional;
import java.util.Set;

public interface MockProviderFactory {

    record MockIdentitySpec(String externalId, String email, String name, boolean emailVerified) {}

    Optional<AuthenticationProvider> create(String method, String displayName,
                                            String redirectUri, MockIdentitySpec identity,
                                            Set<String> scopes);
}
