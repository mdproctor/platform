package io.casehub.platform.authn.spring;

import io.casehub.platform.api.authn.AuthenticationEventListener;
import io.casehub.platform.api.authn.AuthenticationProvider;
import io.casehub.platform.api.authn.ChallengeStore;
import io.casehub.platform.api.authn.IdentityBindingStore;
import io.casehub.platform.api.authn.JwtSigningKeyResolver;
import io.casehub.platform.api.authn.OAuthTokenStore;
import io.casehub.platform.api.authn.RefreshTokenStore;
import io.casehub.platform.api.authn.SessionStore;
import io.casehub.platform.api.authn.UserResolver;
import io.casehub.platform.api.authn.WebAuthnCredentialStore;
import io.casehub.platform.authn.AuthenticationRouterCore;
import io.casehub.platform.authn.JwtIssuerCore;
import io.casehub.platform.authn.SessionManagerCore;
import io.casehub.platform.authn.social.AppleAuthenticationProvider;
import io.casehub.platform.authn.social.ConfigurableOAuthAuthenticationProvider;
import io.casehub.platform.authn.social.ConfigurableOAuthAuthenticationProvider.IdentityMapping;
import io.casehub.platform.authn.social.ConfigurableOAuthAuthenticationProvider.ProviderDefinition;
import io.casehub.platform.authn.social.GoogleAuthenticationProvider;
import io.casehub.platform.authn.social.HttpTokenRefreshClient;
import io.casehub.platform.authn.social.JdkOAuthHttpClient;
import io.casehub.platform.authn.social.OAuthHttpClient;
import io.casehub.platform.authn.social.OAuthProviderDefinitionLoader;
import io.casehub.platform.authn.social.OAuthTokenManagerCore;
import io.casehub.platform.authn.webauthn.WebAuthnAuthenticationProvider;
import io.casehub.platform.authn.webauthn.WebAuthnConfig;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

@AutoConfiguration
@EnableConfigurationProperties(AuthnSpringProperties.class)
public class AuthnSpringAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean
    public AuthenticationEventListener authenticationEventListener(
            org.springframework.context.ApplicationEventPublisher publisher) {
        return new SpringAuthenticationEventBridge(publisher);
    }

    @Bean
    @ConditionalOnMissingBean
    public JwtSigningKeyResolver jwtSigningKeyResolver() {
        return new JwtSigningKeyResolver() {
            @Override
            public java.security.KeyPair signingKeyPair(String tenancyId) {
                throw new UnsupportedOperationException("No JWT signing key configured");
            }

            @Override
            public String keyId(String tenancyId) {
                throw new UnsupportedOperationException("No JWT signing key configured");
            }

            @Override
            public java.util.List<io.casehub.platform.api.authn.PublicKeyDescriptor> publicKeys() {
                return java.util.List.of();
            }
        };
    }

    @Bean
    @ConditionalOnMissingBean
    public UserResolver userResolver() {
        return (email, tenancyId) -> java.util.Optional.empty();
    }

    @Bean
    @ConditionalOnMissingBean
    public ChallengeStore challengeStore() {
        return new ChallengeStore() {
            private final java.util.concurrent.ConcurrentHashMap<String, io.casehub.platform.api.authn.ChallengeRecord> store = new java.util.concurrent.ConcurrentHashMap<>();

            @Override
            public void store(io.casehub.platform.api.authn.ChallengeRecord record) {
                store.put(record.challengeId(), record);
            }

            @Override
            public java.util.Optional<io.casehub.platform.api.authn.ChallengeRecord> consume(String challengeId) {
                return java.util.Optional.ofNullable(store.remove(challengeId));
            }
        };
    }


    @Bean
    @ConditionalOnMissingBean
    public JwtIssuerCore jwtIssuerCore(JwtSigningKeyResolver keyResolver) {
        return new JwtIssuerCore(keyResolver);
    }

    @Bean
    @ConditionalOnMissingBean
    public SessionManagerCore sessionManagerCore(SessionStore sessionStore,
                                                  RefreshTokenStore refreshTokenStore,
                                                  JwtIssuerCore jwtIssuer,
                                                  AuthnSpringProperties props) {
        return new SessionManagerCore(sessionStore, refreshTokenStore, jwtIssuer,
                props.getAccessTokenTtlSeconds(), props.getRefreshTokenTtlSeconds());
    }

    @Bean
    @ConditionalOnMissingBean
    public OAuthHttpClient oAuthHttpClient() {
        return new JdkOAuthHttpClient();
    }


    @Bean
    @ConditionalOnMissingBean
    public io.casehub.platform.api.authn.ProviderConfigStore providerConfigStore() {
        return new io.casehub.platform.api.authn.ProviderConfigStore() {
            private final java.util.concurrent.ConcurrentHashMap<String, io.casehub.platform.api.authn.ProviderCredentials> store = new java.util.concurrent.ConcurrentHashMap<>();
            @Override public java.util.Optional<io.casehub.platform.api.authn.ProviderCredentials> get(String provider) { return java.util.Optional.ofNullable(store.get(provider)); }
            @Override public void store(String provider, io.casehub.platform.api.authn.ProviderCredentials credentials) { store.put(provider, credentials); }
            @Override public void remove(String provider) { store.remove(provider); }
            @Override public java.util.Map<String, io.casehub.platform.api.authn.ProviderCredentials> all() { return java.util.Map.copyOf(store); }
            @Override public boolean isConfigured(String provider) { return store.containsKey(provider); }
        };
    }

    private static void seedProviderConfigFromSpringProps(
            java.util.Map<String, AuthnSpringProperties.SocialProvider> social,
            io.casehub.platform.api.authn.ProviderConfigStore store) {
        for (var entry : social.entrySet()) {
            if (!store.isConfigured(entry.getKey())) {
                var sc = entry.getValue();
                store.store(entry.getKey(), new io.casehub.platform.api.authn.ProviderCredentials(
                        sc.getClientId(), sc.getClientSecret(), sc.getRedirectUri()));
            }
        }
    }

    @Bean
    @ConditionalOnMissingBean(name = "discoveredOAuthProviders")
    public List<OAuthProviderDefinitionLoader.ProviderDescriptor> discoveredOAuthProviders() {
        return OAuthProviderDefinitionLoader.discoverAll(Thread.currentThread().getContextClassLoader());
    }

    @Bean
    @ConditionalOnMissingBean(name = "authenticationProviders")
    public List<AuthenticationProvider> authenticationProviders(
            AuthnSpringProperties props,
            WebAuthnCredentialStore credentialStore,
            OAuthHttpClient httpClient,
            OAuthTokenStore tokenStore,
            IdentityBindingStore bindingStore,
            UserResolver userResolver,
            AuthenticationEventListener eventListener,
            io.casehub.platform.api.authn.ProviderConfigStore providerConfigStore,
            List<OAuthProviderDefinitionLoader.ProviderDescriptor> discoveredOAuthProviders,
            io.casehub.platform.api.authn.MockProviderFactory mockProviderFactory) {
        seedProviderConfigFromSpringProps(props.getSocial(), providerConfigStore);
        var providers = new ArrayList<AuthenticationProvider>();

        var wc = props.getWebauthn();
        if (wc != null && wc.getRpId() != null) {
            WebAuthnConfig webAuthnConfig = new WebAuthnConfig() {
                @Override
                public String rpId() {return wc.getRpId();}

                @Override
                public String rpName() {return wc.getRpName();}

                @Override
                public Set<String> allowedOrigins() {return wc.getAllowedOrigins();}

                @Override
                public long challengeTimeoutSeconds() {return wc.getChallengeTimeoutSeconds();}

                @Override
                public int challengeLength() {return wc.getChallengeLength();}
            };
            providers.add(new WebAuthnAuthenticationProvider(webAuthnConfig, credentialStore, userResolver));
        }

        var storeCredentials = providerConfigStore.all();
        var social           = props.getSocial();
        for (var descriptor : discoveredOAuthProviders) {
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
                var definition   = OAuthProviderDefinitionLoader.merge(descriptor, creds.clientId(), creds.clientSecret(), creds.redirectUri(), configScopes);
                if ("google".equals(descriptor.method())) {
                    providers.add(new GoogleAuthenticationProvider(definition, httpClient, tokenStore, bindingStore, userResolver, eventListener));
                } else {
                    providers.add(new ConfigurableOAuthAuthenticationProvider(definition, httpClient, tokenStore, bindingStore, userResolver, eventListener));
                }
            }
        }
        var discoveredNames = discoveredOAuthProviders.stream().map(OAuthProviderDefinitionLoader.ProviderDescriptor::method).collect(java.util.stream.Collectors.toSet());
        for (var entry : social.entrySet()) {
            var name = entry.getKey();
            if (discoveredNames.contains(name)) {continue;}
            var sc = entry.getValue();
            if (sc.getIdentity() != null) {
                var im = sc.getIdentity();
                java.util.Objects.requireNonNull(sc.getAuthorizationEndpoint(), "Missing authorization-endpoint for provider: " + name);
                java.util.Objects.requireNonNull(sc.getTokenEndpoint(), "Missing token-endpoint for provider: " + name);
                java.util.Objects.requireNonNull(sc.getIdentityEndpoint(), "Missing identity-endpoint for provider: " + name);
                var definition = new ProviderDefinition(
                        name, sc.getDisplayName() != null ? sc.getDisplayName() : name,
                        sc.getClientId(), sc.getClientSecret(), sc.getRedirectUri(),
                        sc.getAuthorizationEndpoint(), sc.getTokenEndpoint(), sc.getIdentityEndpoint(),
                        sc.getScopes() != null ? sc.getScopes() : java.util.Set.of(),
                        new IdentityMapping(im.getExternalId(), im.getEmail(), im.getName(), im.getNameFallback(), im.getEmailVerified()),
                        sc.getRequireVerifiedEmail() != null && sc.getRequireVerifiedEmail());
                providers.add(new ConfigurableOAuthAuthenticationProvider(definition, httpClient, tokenStore, bindingStore, userResolver, eventListener));
            } else if ("apple".equals(name)) {
                providers.add(new AppleAuthenticationProvider(
                        new AppleAuthenticationProvider.AppleConfig(
                                sc.getClientId(),
                                sc.getTeamId() != null ? sc.getTeamId() : "",
                                sc.getKeyId() != null ? sc.getKeyId() : "",
                                sc.getPrivateKey() != null ? sc.getPrivateKey() : "",
                                sc.getRedirectUri()),
                        httpClient, tokenStore, bindingStore, userResolver, eventListener));
            }
        }

        return List.copyOf(providers);
    }

    @Bean
    @ConditionalOnMissingBean
    public AuthenticationRouterCore authenticationRouterCore(
            List<AuthenticationProvider> providers,
            ChallengeStore challengeStore,
            AuthenticationEventListener eventListener,
            io.casehub.platform.authn.ScopeMergingLoginCustomizer scopeMergingCustomizer) {
        return new AuthenticationRouterCore(providers, challengeStore, eventListener, scopeMergingCustomizer);
    }

    @Bean
    @ConditionalOnMissingBean
    public io.casehub.platform.authn.spring.ProviderConfigChangeListener providerConfigChangeListener(
            io.casehub.platform.api.authn.ProviderConfigStore providerConfigStore,
            OAuthHttpClient httpClient,
            OAuthTokenStore tokenStore,
            IdentityBindingStore bindingStore,
            UserResolver userResolver,
            AuthenticationEventListener eventListener,
            AuthenticationRouterCore router,
            List<OAuthProviderDefinitionLoader.ProviderDescriptor> discoveredOAuthProviders,
            AuthnSpringProperties props,
            io.casehub.platform.api.authn.MockProviderFactory mockProviderFactory) {
        return new io.casehub.platform.authn.spring.ProviderConfigChangeListener(
                providerConfigStore, httpClient, tokenStore, bindingStore, userResolver,
                eventListener, router, discoveredOAuthProviders, props, mockProviderFactory);
    }

    @Bean
    @ConditionalOnMissingBean
    public io.casehub.platform.api.authn.MockProviderFactory mockProviderFactory() {
        return (method, displayName, redirectUri, identity, scopes) -> java.util.Optional.empty();
    }


    @Bean
    @ConditionalOnMissingBean
    public OAuthTokenManagerCore oAuthTokenManagerCore(OAuthTokenStore tokenStore,
                                                       OAuthHttpClient httpClient,
                                                       AuthnSpringProperties props,
                                                       AuthenticationEventListener eventListener,
                                                       List<OAuthProviderDefinitionLoader.ProviderDescriptor> discoveredOAuthProviders) {
        var refreshConfigs = new java.util.LinkedHashMap<String, HttpTokenRefreshClient.ProviderRefreshConfig>();
        var social         = props.getSocial();
        for (var descriptor : discoveredOAuthProviders) {
            var sc = social.get(descriptor.method());
            if (sc != null && descriptor.tokenEndpoint() != null) {
                refreshConfigs.put(descriptor.method(), new HttpTokenRefreshClient.ProviderRefreshConfig(
                        descriptor.tokenEndpoint(), sc.getClientId(), sc.getClientSecret()));
            }
        }
        for (var entry : social.entrySet()) {
            if (refreshConfigs.containsKey(entry.getKey())) {continue;}
            var sc = entry.getValue();
            var tokenEndpoint = java.util.Optional.ofNullable(sc.getTokenEndpoint())
                                                  .or(() -> AppleAuthenticationProvider.wellKnownTokenEndpoint(entry.getKey()))
                                                  .orElse(null);
            if (tokenEndpoint != null) {
                var clientSecret = sc.getPrivateKey() != null ? sc.getPrivateKey() : sc.getClientSecret();
                refreshConfigs.put(entry.getKey(), new HttpTokenRefreshClient.ProviderRefreshConfig(
                        tokenEndpoint, sc.getClientId(), clientSecret));
            }
        }

        var refreshClient = refreshConfigs.isEmpty()
                            ? (OAuthTokenManagerCore.TokenRefreshClient) (provider, refreshToken) -> {
            throw new UnsupportedOperationException("No token refresh client configured");
        }
                            : new HttpTokenRefreshClient(httpClient, refreshConfigs);

        return new OAuthTokenManagerCore(tokenStore, refreshClient, eventListener);
    }

    @Bean
    @ConditionalOnMissingBean
    public io.casehub.platform.authn.ScopeRegistryCore scopeRegistryCore(
            org.springframework.context.ApplicationContext applicationContext) {
        var registry = new io.casehub.platform.authn.ScopeRegistryCore();
        var beans = applicationContext.getBeansWithAnnotation(
                io.casehub.platform.api.authn.RequiresScopes.class);
        for (var entry : beans.entrySet()) {
            var targetClass = org.springframework.aop.support.AopUtils.getTargetClass(entry.getValue());
            var annotation = org.springframework.core.annotation.AnnotationUtils.findAnnotation(
                    targetClass, io.casehub.platform.api.authn.RequiresScopes.class);
            if (annotation != null) {
                registry.register(annotation.provider(),
                                  Set.of(annotation.scopes()), targetClass);
            }
        }
        return registry;
    }

    @Bean
    @ConditionalOnMissingBean
    public io.casehub.platform.authn.social.IncrementalConsentHandlerCore incrementalConsentHandlerCore(
            List<AuthenticationProvider> providers) {
        var providerMap = new java.util.HashMap<String, io.casehub.platform.authn.social.AbstractOAuthAuthenticationProvider>();
        for (var p : providers) {
            if (p instanceof io.casehub.platform.authn.social.AbstractOAuthAuthenticationProvider oauth) {
                providerMap.put(oauth.method(), oauth);
            }
        }
        return new io.casehub.platform.authn.social.IncrementalConsentHandlerCore(providerMap);
    }

    @Bean
    @ConditionalOnMissingBean
    public io.casehub.platform.authn.ScopeMergingLoginCustomizer scopeMergingLoginCustomizer(
            io.casehub.platform.authn.ScopeRegistryCore scopeRegistry,
            AuthnSpringProperties props) {
        return new io.casehub.platform.authn.ScopeMergingLoginCustomizer(scopeRegistry, props.isMergeServiceScopes());
    }

    @Bean
    @ConditionalOnMissingBean
    public io.casehub.platform.authn.social.ServiceConnectionProviderCore serviceConnectionProviderCore(
            OAuthTokenStore tokenStore,
            OAuthTokenManagerCore tokenManager,
            io.casehub.platform.authn.ScopeRegistryCore scopeRegistry) {
        return new io.casehub.platform.authn.social.ServiceConnectionProviderCore(tokenStore, tokenManager, scopeRegistry);
    }

    @Bean
    @ConditionalOnMissingBean
    public io.casehub.platform.authn.ConnectionEndpointCore connectionEndpointCore(
            io.casehub.platform.authn.social.ServiceConnectionProviderCore connectionProvider,
            io.casehub.platform.authn.social.IncrementalConsentHandlerCore consentHandler,
            io.casehub.platform.authn.AuthenticationRouterCore authenticationRouter) {
        return new io.casehub.platform.authn.ConnectionEndpointCore(connectionProvider, consentHandler, authenticationRouter);
    }

    @Bean
    @ConditionalOnMissingBean
    public io.casehub.platform.authn.WebAuthnEndpointCore webAuthnEndpointCore(
            io.casehub.platform.api.authn.WebAuthnCredentialStore credentialStore,
            AuthenticationRouterCore authenticationRouter) {
        return new io.casehub.platform.authn.WebAuthnEndpointCore(credentialStore, authenticationRouter);
    }

    @Bean
    @ConditionalOnMissingBean
    public io.casehub.platform.authn.SocialAuthEndpointCore socialAuthEndpointCore(
            AuthenticationRouterCore authenticationRouter) {
        return new io.casehub.platform.authn.SocialAuthEndpointCore(authenticationRouter);
    }

    @Bean
    @ConditionalOnMissingBean
    public io.casehub.platform.authn.SessionEndpointCore sessionEndpointCore(
            AuthenticationRouterCore authenticationRouter,
            SessionManagerCore sessionManager) {
        return new io.casehub.platform.authn.SessionEndpointCore(authenticationRouter, sessionManager);
    }

    @Bean
    @ConditionalOnMissingBean
    public io.casehub.platform.authn.IdentityEndpointCore identityEndpointCore(
            io.casehub.platform.api.identity.CurrentPrincipal currentPrincipal,
            io.casehub.platform.api.authn.ServiceConnectionProvider connectionProvider,
            io.casehub.platform.api.authn.WebAuthnCredentialStore webAuthnStore,
            io.casehub.platform.api.authn.StaticCredentialStore credentialStore,
            io.casehub.platform.api.identity.UserProfileSource profileSource) {
        return new io.casehub.platform.authn.IdentityEndpointCore(currentPrincipal, connectionProvider, webAuthnStore, credentialStore, profileSource);
    }

    @Bean
    @ConditionalOnMissingBean
    public io.casehub.platform.authn.StaticCredentialEndpointCore staticCredentialEndpointCore(
            io.casehub.platform.api.authn.StaticCredentialStore credentialStore) {
        return new io.casehub.platform.authn.StaticCredentialEndpointCore(credentialStore);
    }

}
