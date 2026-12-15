package io.casehub.platform.authn.inmem;

import io.casehub.platform.api.authn.AuthenticationProvider;
import io.casehub.platform.api.authn.MockProviderFactory;
import jakarta.enterprise.context.ApplicationScoped;

import java.util.Optional;
import java.util.Set;

@ApplicationScoped
public class MockOAuthProviderFactory implements MockProviderFactory {

    @Override
    public Optional<AuthenticationProvider> create(String method, String displayName,
                                                   String redirectUri,
                                                   MockProviderFactory.MockIdentitySpec identity,
                                                   Set<String> scopes) {
        return Optional.of(new MockOAuthAuthenticationProvider(
                method, displayName, redirectUri,
                new MockOAuthAuthenticationProvider.MockIdentity(
                        identity.externalId(), identity.email(),
                        identity.name(), identity.emailVerified()),
                scopes));
    }
}
