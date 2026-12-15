package io.casehub.platform.authn.quarkus;

import io.casehub.platform.api.authn.AuthenticationEventListener;
import io.casehub.platform.api.authn.AuthenticationProvider;
import io.casehub.platform.api.authn.ChallengeStore;
import io.casehub.platform.api.authn.IdentityBindingStore;
import io.casehub.platform.api.authn.JwtSigningKeyResolver;
import io.casehub.platform.api.authn.OAuthTokenStore;
import io.casehub.platform.api.authn.RefreshTokenStore;
import io.casehub.platform.api.authn.SessionStore;
import io.casehub.platform.api.authn.UserResolver;
import io.casehub.platform.api.authn.UserStatusResolver;
import io.casehub.platform.api.authn.WebAuthnCredentialStore;
import io.casehub.platform.authn.AuthenticationRouterCore;
import io.casehub.platform.authn.ConnectionEndpointCore;
import io.casehub.platform.authn.CredentialResolutionEndpointCore;
import io.casehub.platform.authn.IdentityEndpointCore;
import io.casehub.platform.authn.JwtIssuerCore;
import io.casehub.platform.authn.SessionEndpointCore;
import io.casehub.platform.authn.SessionManagerCore;
import io.casehub.platform.authn.SocialAuthEndpointCore;
import io.casehub.platform.authn.StaticCredentialEndpointCore;
import io.casehub.platform.authn.WebAuthnEndpointCore;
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
import io.casehub.platform.registration.UserProvisioner;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Produces;
import jakarta.inject.Singleton;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

@ApplicationScoped
public class AuthnBeans {

    @Produces
    @ApplicationScoped
    public JwtIssuerCore jwtIssuerCore(JwtSigningKeyResolver keyResolver) {
        return new JwtIssuerCore(keyResolver);
    }

    @Produces
    @ApplicationScoped
    public SessionManagerCore sessionManagerCore(SessionStore sessionStore,
                                                  RefreshTokenStore refreshTokenStore,
                                                  JwtIssuerCore jwtIssuer,
                                                  AuthnConfig config,
                                                  UserStatusResolver userStatusResolver) {
        return new SessionManagerCore(sessionStore, refreshTokenStore, jwtIssuer,
                config.accessTokenTtlSeconds(), config.refreshTokenTtlSeconds(),
                userStatusResolver);
    }

    @Produces
    @ApplicationScoped
    public OAuthHttpClient oAuthHttpClient() {
        return new JdkOAuthHttpClient();
    }


    @Produces
    @Singleton
    @jakarta.inject.Named("discoveredOAuthProviders")
    public List<OAuthProviderDefinitionLoader.ProviderDescriptor> discoveredOAuthProviders() {
        return OAuthProviderDefinitionLoader.discoverAll(Thread.currentThread().getContextClassLoader());
    }


    static void seedProviderConfig(java.util.Map<String, AuthnConfig.SocialProvider> social,
                                   io.casehub.platform.api.authn.ProviderConfigStore store) {
        for (var entry : social.entrySet()) {
            if (!store.isConfigured(entry.getKey())) {
                var sc = entry.getValue();
                store.store(entry.getKey(), new io.casehub.platform.api.authn.ProviderCredentials(
                        sc.clientId(), sc.clientSecret(), sc.redirectUri()));
            }
        }
    }

    @Produces
    @Singleton
    public List<AuthenticationProvider> authenticationProviders(
            AuthnConfig config,
            WebAuthnCredentialStore credentialStore,
            OAuthHttpClient httpClient,
            OAuthTokenStore tokenStore,
            IdentityBindingStore bindingStore,
            UserResolver userResolver,
            AuthenticationEventListener eventListener,
            UserProvisioner userProvisioner,
            UserStatusResolver userStatusResolver,
            io.casehub.platform.api.authn.ProviderConfigStore providerConfigStore,
            jakarta.enterprise.inject.Instance<AuthenticationProvider> additionalProviders,
            @jakarta.inject.Named("discoveredOAuthProviders") List<OAuthProviderDefinitionLoader.ProviderDescriptor> discovered,
            io.casehub.platform.api.authn.MockProviderFactory mockProviderFactory) {
        seedProviderConfig(config.social(), providerConfigStore);

        var providers = new ArrayList<AuthenticationProvider>();

        for (var provider : additionalProviders) {
            providers.add(provider);
        }

        config.webauthn().ifPresent(wc -> {
            WebAuthnConfig webAuthnConfig = new WebAuthnConfig() {
                @Override
                public String rpId() {return wc.rpId();}

                @Override
                public String rpName() {return wc.rpName();}

                @Override
                public Set<String> allowedOrigins() {return wc.allowedOrigins();}

                @Override
                public long challengeTimeoutSeconds() {return wc.challengeTimeoutSeconds();}

                @Override
                public int challengeLength() {return wc.challengeLength();}
            };
            providers.add(new WebAuthnAuthenticationProvider(webAuthnConfig, credentialStore, userResolver));
        });

        var storeCredentials = providerConfigStore.all();
        for (var descriptor : discovered) {
            if (Boolean.TRUE.equals(descriptor.mock())) {
                var mi = descriptor.mockIdentity();
                if (mi != null) {
                    var redirectUri = config.social().containsKey(descriptor.method())
                                      ? config.social().get(descriptor.method()).redirectUri() : "http://localhost/callback";
                    mockProviderFactory.create(descriptor.method(), descriptor.displayName(), redirectUri,
                                               new io.casehub.platform.api.authn.MockProviderFactory.MockIdentitySpec(
                                                       mi.externalId(), mi.email(), mi.name(),
                                                       mi.emailVerified() != null && mi.emailVerified()),
                                               descriptor.scopes() != null ? descriptor.scopes() : Set.of())
                                       .ifPresent(providers::add);
                }
                continue;
            }
            var creds = storeCredentials.get(descriptor.method());
            if (creds != null) {
                var configScopes = config.social().containsKey(descriptor.method())
                                   ? config.social().get(descriptor.method()).scopes().orElse(null)
                                   : null;
                var definition = OAuthProviderDefinitionLoader.merge(descriptor, creds.clientId(), creds.clientSecret(), creds.redirectUri(), configScopes);
                if ("google".equals(descriptor.method())) {
                    providers.add(new GoogleAuthenticationProvider(definition, httpClient, tokenStore, bindingStore, userResolver, eventListener, userProvisioner, userStatusResolver));
                } else {
                    providers.add(new ConfigurableOAuthAuthenticationProvider(definition, httpClient, tokenStore, bindingStore, userResolver, eventListener, userProvisioner, userStatusResolver));
                }
            }
        }
        var discoveredNames = discovered.stream().map(OAuthProviderDefinitionLoader.ProviderDescriptor::method).collect(java.util.stream.Collectors.toSet());
        var social          = config.social();
        for (var entry : social.entrySet()) {
            var name = entry.getKey();
            if (discoveredNames.contains(name)) {continue;}
            var sc = entry.getValue();
            if (sc.identity().isPresent()) {
                var im = sc.identity().get();
                var definition = new ProviderDefinition(
                        name, sc.displayName().orElse(name),
                        sc.clientId(), sc.clientSecret(), sc.redirectUri(),
                        sc.authorizationEndpoint().orElseThrow(() -> new IllegalStateException("Missing authorization-endpoint for provider: " + name)),
                        sc.tokenEndpoint().orElseThrow(() -> new IllegalStateException("Missing token-endpoint for provider: " + name)),
                        sc.identityEndpoint().orElseThrow(() -> new IllegalStateException("Missing identity-endpoint for provider: " + name)),
                        sc.scopes().orElse(Set.of()),
                        new IdentityMapping(im.externalId(), im.email(), im.name().orElse(null), im.nameFallback().orElse(null), im.emailVerified().orElse(null)),
                        sc.requireVerifiedEmail().orElse(false));
                providers.add(new ConfigurableOAuthAuthenticationProvider(definition, httpClient, tokenStore, bindingStore, userResolver, eventListener, userProvisioner, userStatusResolver));
            } else if ("apple".equals(name)) {
                providers.add(new AppleAuthenticationProvider(
                        new AppleAuthenticationProvider.AppleConfig(
                                sc.clientId(),
                                sc.teamId().orElse(""),
                                sc.keyId().orElse(""),
                                sc.privateKey().orElse(""),
                                sc.redirectUri()),
                        httpClient, tokenStore, bindingStore, userResolver, eventListener, userProvisioner, userStatusResolver));
            }
        }

        return List.copyOf(providers);
    }

    @Produces
    @ApplicationScoped
    public AuthenticationRouterCore authenticationRouterCore(
            List<AuthenticationProvider> providers,
            ChallengeStore challengeStore,
            AuthenticationEventListener eventListener,
            io.casehub.platform.authn.ScopeMergingLoginCustomizer scopeMergingCustomizer) {
        return new AuthenticationRouterCore(providers, challengeStore, eventListener, scopeMergingCustomizer);
    }

    public void onProviderConfigChanged(
            @jakarta.enterprise.event.Observes io.casehub.platform.authn.ProviderConfigChangedEvent event,
            io.casehub.platform.api.authn.ProviderConfigStore providerConfigStore,
            WebAuthnCredentialStore credentialStore,
            OAuthHttpClient httpClient,
            OAuthTokenStore tokenStore,
            IdentityBindingStore bindingStore,
            UserResolver userResolver,
            AuthenticationEventListener eventListener,
            UserProvisioner userProvisioner,
            UserStatusResolver userStatusResolver,
            jakarta.enterprise.inject.Instance<AuthenticationProvider> additionalProviders,
            AuthenticationRouterCore router,
            @jakarta.inject.Named("discoveredOAuthProviders") List<OAuthProviderDefinitionLoader.ProviderDescriptor> discovered,
            AuthnConfig config,
            io.casehub.platform.api.authn.MockProviderFactory mockProviderFactory) {
        var storeCredentials = providerConfigStore.all();
        var providers        = new ArrayList<AuthenticationProvider>();

        for (var provider : additionalProviders) {
            providers.add(provider);
        }

        config.webauthn().ifPresent(wc -> {
            WebAuthnConfig webAuthnConfig = new WebAuthnConfig() {
                @Override
                public String rpId() {return wc.rpId();}

                @Override
                public String rpName() {return wc.rpName();}

                @Override
                public Set<String> allowedOrigins() {return wc.allowedOrigins();}

                @Override
                public long challengeTimeoutSeconds() {return wc.challengeTimeoutSeconds();}

                @Override
                public int challengeLength() {return wc.challengeLength();}
            };
            providers.add(new WebAuthnAuthenticationProvider(webAuthnConfig, credentialStore, userResolver));
        });

        for (var descriptor : discovered) {
            if (Boolean.TRUE.equals(descriptor.mock())) {
                var mi = descriptor.mockIdentity();
                if (mi != null) {
                    var redirectUri = config.social().containsKey(descriptor.method())
                                      ? config.social().get(descriptor.method()).redirectUri() : "http://localhost/callback";
                    mockProviderFactory.create(descriptor.method(), descriptor.displayName(), redirectUri,
                                               new io.casehub.platform.api.authn.MockProviderFactory.MockIdentitySpec(
                                                       mi.externalId(), mi.email(), mi.name(),
                                                       mi.emailVerified() != null && mi.emailVerified()),
                                               descriptor.scopes() != null ? descriptor.scopes() : Set.of())
                                       .ifPresent(providers::add);
                }
                continue;
            }
            var creds = storeCredentials.get(descriptor.method());
            if (creds != null) {
                var configScopes = config.social().containsKey(descriptor.method())
                                   ? config.social().get(descriptor.method()).scopes().orElse(null) : null;
                var definition = OAuthProviderDefinitionLoader.merge(descriptor,
                                                                     creds.clientId(), creds.clientSecret(), creds.redirectUri(), configScopes);
                if ("google".equals(descriptor.method())) {
                    providers.add(new GoogleAuthenticationProvider(definition, httpClient, tokenStore,
                                                                   bindingStore, userResolver, eventListener, userProvisioner, userStatusResolver));
                } else {
                    providers.add(new ConfigurableOAuthAuthenticationProvider(definition, httpClient, tokenStore,
                                                                              bindingStore, userResolver, eventListener, userProvisioner, userStatusResolver));
                }
            }
        }

        var discoveredNames = discovered.stream().map(OAuthProviderDefinitionLoader.ProviderDescriptor::method).collect(java.util.stream.Collectors.toSet());
        var social          = config.social();
        for (var entry : social.entrySet()) {
            var name = entry.getKey();
            if (discoveredNames.contains(name)) {continue;}
            var sc = entry.getValue();
            if (sc.identity().isPresent()) {
                var im = sc.identity().get();
                var definition = new ProviderDefinition(
                        name, sc.displayName().orElse(name),
                        sc.clientId(), sc.clientSecret(), sc.redirectUri(),
                        sc.authorizationEndpoint().orElseThrow(() -> new IllegalStateException("Missing authorization-endpoint for provider: " + name)),
                        sc.tokenEndpoint().orElseThrow(() -> new IllegalStateException("Missing token-endpoint for provider: " + name)),
                        sc.identityEndpoint().orElseThrow(() -> new IllegalStateException("Missing identity-endpoint for provider: " + name)),
                        sc.scopes().orElse(Set.of()),
                        new IdentityMapping(im.externalId(), im.email(), im.name().orElse(null), im.nameFallback().orElse(null), im.emailVerified().orElse(null)),
                        sc.requireVerifiedEmail().orElse(false));
                providers.add(new ConfigurableOAuthAuthenticationProvider(definition, httpClient, tokenStore,
                                                                          bindingStore, userResolver, eventListener, userProvisioner, userStatusResolver));
            } else if ("apple".equals(name)) {
                providers.add(new AppleAuthenticationProvider(
                        new AppleAuthenticationProvider.AppleConfig(
                                sc.clientId(), sc.teamId().orElse(""), sc.keyId().orElse(""),
                                sc.privateKey().orElse(""), sc.redirectUri()),
                        httpClient, tokenStore, bindingStore, userResolver, eventListener, userProvisioner, userStatusResolver));
            }
        }

        router.updateProviders(providers);
    }


    @Produces
    @ApplicationScoped
    public OAuthTokenManagerCore oAuthTokenManagerCore(OAuthTokenStore tokenStore,
                                                       OAuthHttpClient httpClient,
                                                       AuthnConfig config,
                                                       AuthenticationEventListener eventListener,
                                                       @jakarta.inject.Named("discoveredOAuthProviders") List<OAuthProviderDefinitionLoader.ProviderDescriptor> discoveredProviders) {
        var refreshConfigs = new java.util.LinkedHashMap<String, HttpTokenRefreshClient.ProviderRefreshConfig>();
        var social         = config.social();
        for (var descriptor : discoveredProviders) {
            var sc = social.get(descriptor.method());
            if (sc != null && descriptor.tokenEndpoint() != null) {
                refreshConfigs.put(descriptor.method(), new HttpTokenRefreshClient.ProviderRefreshConfig(
                        descriptor.tokenEndpoint(), sc.clientId(), sc.clientSecret()));
            }
        }
        for (var entry : social.entrySet()) {
            if (refreshConfigs.containsKey(entry.getKey())) {continue;}
            var sc = entry.getValue();
            var tokenEndpoint = sc.tokenEndpoint()
                                  .or(() -> AppleAuthenticationProvider.wellKnownTokenEndpoint(entry.getKey()))
                                  .orElse(null);
            if (tokenEndpoint != null) {
                refreshConfigs.put(entry.getKey(), new HttpTokenRefreshClient.ProviderRefreshConfig(
                        tokenEndpoint, sc.clientId(), sc.privateKey().orElse(sc.clientSecret())));
            }
        }

        var refreshClient = refreshConfigs.isEmpty()
                            ? (OAuthTokenManagerCore.TokenRefreshClient) (provider, refreshToken) -> {
            throw new UnsupportedOperationException("No token refresh client configured");
        }
                            : new HttpTokenRefreshClient(httpClient, refreshConfigs);

        return new OAuthTokenManagerCore(tokenStore, refreshClient, eventListener);
    }

    @Produces
    @ApplicationScoped
    public io.casehub.platform.authn.ScopeRegistryCore scopeRegistryCore(
            jakarta.enterprise.inject.spi.BeanManager beanManager) {
        var registry = new io.casehub.platform.authn.ScopeRegistryCore();
        for (var bean : beanManager.getBeans(Object.class)) {
            var annotation = bean.getBeanClass().getAnnotation(io.casehub.platform.api.authn.RequiresScopes.class);
            if (annotation != null) {
                registry.register(annotation.provider(), Set.of(annotation.scopes()), bean.getBeanClass());
            }
        }
        return registry;
    }

    @Produces
    @ApplicationScoped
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

    @Produces
    @ApplicationScoped
    public io.casehub.platform.authn.ScopeMergingLoginCustomizer scopeMergingLoginCustomizer(
            io.casehub.platform.authn.ScopeRegistryCore scopeRegistry,
            AuthnConfig config) {
        return new io.casehub.platform.authn.ScopeMergingLoginCustomizer(scopeRegistry, config.mergeServiceScopes());
    }

    @Produces
    @ApplicationScoped
    public io.casehub.platform.authn.social.ServiceConnectionProviderCore serviceConnectionProviderCore(
            OAuthTokenStore tokenStore,
            OAuthTokenManagerCore tokenManager,
            io.casehub.platform.authn.ScopeRegistryCore scopeRegistry) {
        return new io.casehub.platform.authn.social.ServiceConnectionProviderCore(tokenStore, tokenManager, scopeRegistry);
    }

    @Produces
    @ApplicationScoped
    public ConnectionEndpointCore connectionEndpointCore(
            io.casehub.platform.authn.social.ServiceConnectionProviderCore connectionProvider,
            io.casehub.platform.authn.social.IncrementalConsentHandlerCore consentHandler,
            io.casehub.platform.authn.AuthenticationRouterCore authenticationRouter) {
        return new ConnectionEndpointCore(connectionProvider, consentHandler, authenticationRouter);
    }

    @Produces
    @ApplicationScoped
    public WebAuthnEndpointCore webAuthnEndpointCore(
            WebAuthnCredentialStore credentialStore,
            AuthenticationRouterCore authenticationRouter) {
        return new WebAuthnEndpointCore(credentialStore, authenticationRouter);
    }

    @Produces
    @ApplicationScoped
    public SocialAuthEndpointCore socialAuthEndpointCore(
            AuthenticationRouterCore authenticationRouter) {
        return new SocialAuthEndpointCore(authenticationRouter);
    }

    @Produces
    @ApplicationScoped
    public SessionEndpointCore sessionEndpointCore(
            AuthenticationRouterCore authenticationRouter,
            SessionManagerCore sessionManager) {
        return new SessionEndpointCore(authenticationRouter, sessionManager);
    }

    @Produces
    @ApplicationScoped
    public IdentityEndpointCore identityEndpointCore(
            io.casehub.platform.api.identity.CurrentPrincipal currentPrincipal,
            io.casehub.platform.api.authn.ServiceConnectionProvider connectionProvider,
            WebAuthnCredentialStore webAuthnStore,
            io.casehub.platform.api.authn.StaticCredentialStore credentialStore,
            io.casehub.platform.api.identity.UserProfileSource profileSource) {
        return new IdentityEndpointCore(currentPrincipal, connectionProvider, webAuthnStore, credentialStore, profileSource);
    }

    @Produces
    @ApplicationScoped
    public StaticCredentialEndpointCore staticCredentialEndpointCore(
            io.casehub.platform.api.authn.StaticCredentialStore credentialStore) {
        return new StaticCredentialEndpointCore(credentialStore);
    }

    @Produces
    @ApplicationScoped
    public CredentialResolutionEndpointCore credentialResolutionEndpointCore(
            io.casehub.platform.api.credentials.AgentCredentialResolver resolver) {
        return new CredentialResolutionEndpointCore(resolver);
    }


}
