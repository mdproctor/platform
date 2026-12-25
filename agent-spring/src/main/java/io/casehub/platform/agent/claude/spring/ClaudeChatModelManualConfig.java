package io.casehub.platform.agent.claude.spring;

import io.casehub.platform.agent.router.ChatModelBackend;
import io.casehub.platform.agent.router.SimpleChatModelBackend;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

@AutoConfiguration
@EnableConfigurationProperties(AnthropicChatModelSpringProperties.class)
public class ClaudeChatModelManualConfig {

    @Bean
    public ChatModelBackend chatModelBackend(
            AnthropicChatModelSpringProperties anthropicConfig,
            ObjectProvider<io.casehub.platform.agent.config.AgentManifestResult> manifest,
            @Value("${casehub.platform.agent.default-backend:claude}") String defaultBackend) {
        String vendor = defaultBackend;
        var    props  = new java.util.LinkedHashMap<String, String>();
        anthropicConfig.apiKey().ifPresent(k -> props.put("credential", k));
        props.put("model", anthropicConfig.defaultModel());
        props.put("max-tokens", String.valueOf(anthropicConfig.maxTokens()));
        if (anthropicConfig.cacheSystemMessages()) {props.put("cacheSystemMessages", "true");}
        if (anthropicConfig.cacheTools()) {props.put("cacheTools", "true");}
        var result = manifest.getIfAvailable();
        if (result != null) {
            if (result.defaultBackendKey() != null) {vendor = result.defaultBackendKey();}
            props.putAll(result.providers().getOrDefault(vendor, java.util.Map.of()));
        }
        return new SimpleChatModelBackend(vendor,
                                          io.casehub.platform.agent.vendor.VendorChatModelFactory.create(vendor, props));
    }
}
