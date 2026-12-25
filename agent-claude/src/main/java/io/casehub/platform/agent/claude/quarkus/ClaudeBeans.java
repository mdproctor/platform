package io.casehub.platform.agent.claude.quarkus;

import io.casehub.platform.agent.claude.config.AnthropicChatModelConfig;
import io.casehub.platform.agent.router.ChatModelBackend;
import io.casehub.platform.agent.router.SimpleChatModelBackend;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Produces;

@ApplicationScoped
public class ClaudeBeans {

    @Inject
    AnthropicChatModelConfig anthropicConfig;

    @Inject
    jakarta.enterprise.inject.Instance<io.casehub.platform.agent.config.AgentManifestResult> manifest;

    @Produces
    @ApplicationScoped
    public ChatModelBackend chatModelBackend() {
        String vendor = resolveVendor();
        var    props  = resolveProps(vendor);
        return new SimpleChatModelBackend(vendor,
                                          io.casehub.platform.agent.vendor.VendorChatModelFactory.create(vendor, props));
    }

    @Produces
    @ApplicationScoped
    public dev.langchain4j.model.chat.StreamingChatModel streamingChatModel() {
        String vendor = resolveVendor();
        var    props  = resolveProps(vendor);
        return io.casehub.platform.agent.vendor.VendorChatModelFactory.createStreaming(vendor, props);
    }

    private String resolveVendor() {
        if (manifest.isResolvable()) {
            var key = manifest.get().defaultBackendKey();
            if (key != null) {return key;}
        }
        return "claude";
    }

    private java.util.Map<String, String> resolveProps(String vendor) {
        var props = new java.util.LinkedHashMap<String, String>();
        // Defaults from properties config
        anthropicConfig.apiKey().ifPresent(k -> props.put("credential", k));
        props.put("model", anthropicConfig.defaultModel());
        props.put("max-tokens", String.valueOf(anthropicConfig.maxTokens()));
        if (anthropicConfig.cacheSystemMessages()) {props.put("cacheSystemMessages", "true");}
        if (anthropicConfig.cacheTools()) {props.put("cacheTools", "true");}
        // Manifest overrides
        if (manifest.isResolvable()) {
            var manifestProps = manifest.get().providers().getOrDefault(vendor, java.util.Map.of());
            props.putAll(manifestProps);
        }
        return props;
    }
}
