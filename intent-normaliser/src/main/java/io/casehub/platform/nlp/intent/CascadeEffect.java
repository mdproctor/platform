package io.casehub.platform.nlp.intent;

import java.util.List;

public record CascadeEffect(String originalCandidateId, String newCandidateId,
                              List<ComponentRef> collapsedComponents, boolean archived) {
    public CascadeEffect {
        collapsedComponents = List.copyOf(collapsedComponents);
    }
}
