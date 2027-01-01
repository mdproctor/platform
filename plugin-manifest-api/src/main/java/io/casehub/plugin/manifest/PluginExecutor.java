package io.casehub.plugin.manifest;

import java.util.Map;

public interface PluginExecutor {
    boolean supports(PluginManifest manifest);
    Object execute(PluginManifest manifest, Map<String, Object> params);
}
