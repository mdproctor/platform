package io.casehub.platform.authn;

import io.casehub.platform.api.authn.AuthenticationProvider;
import io.casehub.platform.api.authn.MockProviderFactory;
import io.quarkus.arc.DefaultBean;
import jakarta.enterprise.context.ApplicationScoped;

import java.util.Optional;
import java.util.Set;

@DefaultBean
@ApplicationScoped
public class NoOpMockProviderFactory implements MockProviderFactory {

    @Override
    public Optional<AuthenticationProvider> create(String method, String displayName,
                                                   String redirectUri,
                                                   MockProviderFactory.MockIdentitySpec identity,
                                                   Set<String> scopes) {
        return Optional.empty();
    }
}
