package io.casehub.plugin.catalog.core;

import io.casehub.plugin.manifest.PluginExecutor;
import io.casehub.plugin.manifest.PluginManifest;
import io.quarkus.arc.DefaultBean;
import jakarta.enterprise.context.ApplicationScoped;

import java.util.Map;

@DefaultBean
@ApplicationScoped
public class NoOpPluginExecutor implements PluginExecutor {

    @Override
    public boolean supports(PluginManifest manifest) {
        return true;
    }

    @Override
    public Object execute(PluginManifest manifest, Map<String, Object> params) {
        throw new UnsupportedOperationException(
            "No executor available for format: " + manifest.content().format());
    }
}
