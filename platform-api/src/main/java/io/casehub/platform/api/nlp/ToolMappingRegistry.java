package io.casehub.platform.api.nlp;

import java.util.Optional;
import java.util.Set;

public interface ToolMappingRegistry {
    void register(ToolMapping mapping);
    Optional<ToolMapping> resolve(String intentName, String namespace);
    Set<ToolMapping> allMappings(String namespace);
}
