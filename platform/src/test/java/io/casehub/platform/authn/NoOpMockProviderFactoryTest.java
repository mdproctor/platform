package io.casehub.platform.authn;

import io.casehub.platform.api.authn.MockProviderFactory;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class NoOpMockProviderFactoryTest {

    @Test
    void create_returns_empty() {
        var factory = new NoOpMockProviderFactory();
        var result = factory.create("mock-slack", "Slack (Mock)", "http://localhost/callback",
                new MockProviderFactory.MockIdentitySpec("ext-1", "dev@localhost", "Dev", true),
                Set.of("identity.basic"));
        assertThat(result).isEmpty();
    }
}
