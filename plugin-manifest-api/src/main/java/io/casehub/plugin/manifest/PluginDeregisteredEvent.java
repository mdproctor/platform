package io.casehub.plugin.manifest;

public record PluginDeregisteredEvent(PluginIdentity identity) {
    public PluginDeregisteredEvent {
        if (identity == null) { throw new IllegalArgumentException("identity must not be null"); }
    }
}
