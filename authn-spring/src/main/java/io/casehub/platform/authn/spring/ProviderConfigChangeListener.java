package io.casehub.platform.authn.spring;

import io.casehub.platform.api.authn.AuthenticationEventListener;
import io.casehub.platform.api.authn.AuthenticationProvider;
import io.casehub.platform.api.authn.IdentityBindingStore;
import io.casehub.platform.api.authn.OAuthTokenStore;
import io.casehub.platform.api.authn.ProviderConfigStore;
import io.casehub.platform.api.authn.UserResolver;
import io.casehub.platform.authn.AuthenticationRouterCore;
import io.casehub.platform.authn.ProviderConfigChangedEvent;
import io.casehub.platform.authn.social.ConfigurableOAuthAuthenticationProvider;
import io.casehub.platform.authn.social.GoogleAuthenticationProvider;
import io.casehub.platform.authn.social.OAuthHttpClient;
import io.casehub.platform.authn.social.OAuthProviderDefinitionLoader;
import org.springframework.context.event.EventListener;

import java.util.ArrayList;
import java.util.List;

public class ProviderConfigChangeListener {

    private final ProviderConfigStore                                    providerConfigStore;
    private final OAuthHttpClient                                        httpClient;
    private final OAuthTokenStore                                        tokenStore;
    private final IdentityBindingStore                                   bindingStore;
    private final UserResolver                                           userResolver;
    private final AuthenticationEventListener                            eventListener;
    private final AuthenticationRouterCore                               router;
    private final List<OAuthProviderDefinitionLoader.ProviderDescriptor> discovered;
    private final AuthnSpringProperties                                  props;
    private final io.casehub.platform.api.authn.MockProviderFactory      mockProviderFactory;

    public ProviderConfigChangeListener(ProviderConfigStore providerConfigStore,
                                        OAuthHttpClient httpClient,
                                        OAuthTokenStore tokenStore,
                                        IdentityBindingStore bindingStore,
                                        UserResolver userResolver,
                                        AuthenticationEventListener eventListener,
                                        AuthenticationRouterCore router,
                                        List<OAuthProviderDefinitionLoader.ProviderDescriptor> discovered,
                                        AuthnSpringProperties props,
                                        io.casehub.platform.api.authn.MockProviderFactory mockProviderFactory) {
        this.providerConfigStore = providerConfigStore;
        this.httpClient          = httpClient;
        this.tokenStore          = tokenStore;
        this.bindingStore        = bindingStore;
        this.userResolver        = userResolver;
        this.eventListener       = eventListener;
        this.router              = router;
        this.discovered          = discovered;
        this.props               = props;
        this.mockProviderFactory = mockProviderFactory;
    }

    @EventListener
    public void onProviderConfigChanged(ProviderConfigChangedEvent event) {
        var storeCredentials = providerConfigStore.all();
        var providers        = new ArrayList<AuthenticationProvider>();
        var social           = props.getSocial();
        for (var descriptor : discovered) {
            if (Boolean.TRUE.equals(descriptor.mock())) {
                var mi = descriptor.mockIdentity();
                if (mi != null) {
                    var redirectUri = social.containsKey(descriptor.method())
                                      ? social.get(descriptor.method()).getRedirectUri() : "http://localhost/callback";
                    mockProviderFactory.create(descriptor.method(), descriptor.displayName(), redirectUri,
                                               new io.casehub.platform.api.authn.MockProviderFactory.MockIdentitySpec(
                                                       mi.externalId(), mi.email(), mi.name(),
                                                       mi.emailVerified() != null && mi.emailVerified()),
                                               descriptor.scopes() != null ? descriptor.scopes() : java.util.Set.of())
                                       .ifPresent(providers::add);
                }
                continue;
            }
            var creds = storeCredentials.get(descriptor.method());
            if (creds != null) {
                var sc           = social.get(descriptor.method());
                var configScopes = sc != null ? sc.getScopes() : null;
                var definition = OAuthProviderDefinitionLoader.merge(descriptor,
                                                                     creds.clientId(), creds.clientSecret(), creds.redirectUri(), configScopes);
                if ("google".equals(descriptor.method())) {
                    providers.add(new GoogleAuthenticationProvider(definition, httpClient, tokenStore,
                                                                   bindingStore, userResolver, eventListener));
                } else {
                    providers.add(new ConfigurableOAuthAuthenticationProvider(definition, httpClient, tokenStore,
                                                                              bindingStore, userResolver, eventListener));
                }
            }
        }
        router.updateProviders(providers);
    }
}
