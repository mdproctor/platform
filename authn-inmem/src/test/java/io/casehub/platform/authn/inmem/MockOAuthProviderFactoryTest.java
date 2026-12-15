package io.casehub.platform.authn.inmem;

import io.casehub.platform.api.authn.AuthenticationContext;
import io.casehub.platform.api.authn.AuthenticationMethodType;
import io.casehub.platform.api.authn.ChallengeRecord;
import io.casehub.platform.api.authn.MockProviderFactory;
import io.casehub.platform.api.identity.PrincipalId;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class MockOAuthProviderFactoryTest {

    private final MockOAuthProviderFactory factory = new MockOAuthProviderFactory();

    @Test
    void create_returns_provider_with_correct_method() {
        var result = factory.create("mock-slack", "Slack (Mock)", "http://localhost/callback",
                new MockProviderFactory.MockIdentitySpec("ext-1", "dev@localhost", "Dev User", true),
                Set.of("identity.basic"));
        assertThat(result).isPresent();
        assertThat(result.get().method()).isEqualTo("mock-slack");
    }

    @Test
    void create_returns_provider_with_correct_descriptor() {
        var result = factory.create("mock-github", "GitHub (Mock)", "http://localhost/callback",
                new MockProviderFactory.MockIdentitySpec("gh-1", "dev@github.com", "GH Dev", false),
                Set.of("user:email"));
        assertThat(result).isPresent();
        var descriptor = result.get().descriptor();
        assertThat(descriptor.providerId()).isEqualTo("mock-github");
        assertThat(descriptor.displayName()).isEqualTo("GitHub (Mock)");
        assertThat(descriptor.type()).isEqualTo(AuthenticationMethodType.OAUTH);
        assertThat(descriptor.defaultScopes()).containsExactly("user:email");
    }

    @Test
    void created_provider_initiates_and_verifies() {
        var result = factory.create("mock-slack", "Slack (Mock)", "https://app/callback",
                new MockProviderFactory.MockIdentitySpec("mock-1", "dev@localhost", "Dev", true),
                Set.of("identity.basic"));
        assertThat(result).isPresent();

        var provider = result.get();
        var context = new AuthenticationContext("mock-slack", "tenant-1", "https://example.com", Optional.empty(), Map.of());
        var challenge = provider.initiate(context);
        assertThat(challenge.challengeId()).isNotBlank();

        var authResult = provider.verify(
                new ChallengeRecord(challenge.challengeId(), "mock-slack", "tenant-1",
                        null, Instant.now(), challenge.expiresAt()),
                Map.of("code", "mock-code"));
        assertThat(authResult.principal()).isEqualTo(PrincipalId.human("mock-1"));
        assertThat(authResult.metadata()).containsEntry("mock", true);
    }
}
