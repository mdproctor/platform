package io.casehub.platform.nlp.intent;

import io.casehub.platform.api.nlp.ToolMapping;
import io.casehub.platform.api.nlp.ToolMappingRegistry;
import jakarta.enterprise.context.ApplicationScoped;

import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

@ApplicationScoped
public class InMemoryToolMappingRegistry implements ToolMappingRegistry {

    private final ConcurrentHashMap<String, ToolMapping> mappings = new ConcurrentHashMap<>();

    @Override
    public void register(ToolMapping mapping) {
        Objects.requireNonNull(mapping, "mapping");
        mappings.put(key(mapping.intentName(), mapping.namespace()), mapping);
    }

    @Override
    public Optional<ToolMapping> resolve(String intentName, String namespace) {
        return Optional.ofNullable(mappings.get(key(intentName, namespace)));
    }

    @Override
    public Set<ToolMapping> allMappings(String namespace) {
        return mappings.values().stream()
                .filter(m -> m.namespace().equals(namespace))
                .collect(Collectors.toUnmodifiableSet());
    }

    private static String key(String intentName, String namespace) {
        return namespace + ":" + intentName;
    }
}
