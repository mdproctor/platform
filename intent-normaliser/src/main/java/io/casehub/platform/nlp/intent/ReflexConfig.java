package io.casehub.platform.nlp.intent;

import io.smallrye.config.ConfigMapping;

import java.util.List;
import java.util.Optional;

@ConfigMapping(prefix = "casehub.reflex")
public interface ReflexConfig {
    Optional<List<String>> namespaces();
}
