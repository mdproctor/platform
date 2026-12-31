package io.casehub.plugin.manifest;

public record PluginRegisteredEvent(PluginManifest manifest, RegistrationPhase phase) {
    public PluginRegisteredEvent {
        if (manifest == null) { throw new IllegalArgumentException("manifest must not be null"); }
        if (phase == null) { throw new IllegalArgumentException("phase must not be null"); }
    }
}
