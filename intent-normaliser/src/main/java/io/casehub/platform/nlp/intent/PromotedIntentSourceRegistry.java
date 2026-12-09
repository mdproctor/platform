package io.casehub.platform.nlp.intent;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public class PromotedIntentSourceRegistry {

    public record PromotedSource(String promotedIntentName, String namespace,
                                  String candidateId, Set<String> parameters,
                                  List<String> variations) {
        public PromotedSource {
            parameters = Set.copyOf(parameters);
            variations = List.copyOf(variations);
        }
    }

    private final ConcurrentHashMap<String, PromotedSource> sources = new ConcurrentHashMap<>();

    public void recordSource(String promotedIntentName, String namespace,
                              String candidateId, Set<String> parameters,
                              List<String> variations) {
        String key = namespace + ":" + promotedIntentName;
        sources.putIfAbsent(key, new PromotedSource(promotedIntentName, namespace,
            candidateId, parameters, variations));
    }

    public Optional<PromotedSource> findSource(String intentName, String namespace) {
        return Optional.ofNullable(sources.get(namespace + ":" + intentName));
    }

    public Optional<String> candidateIdFor(String intentName, String namespace) {
        return findSource(intentName, namespace).map(PromotedSource::candidateId);
    }

    public List<PromotedSource> allPromotedSources() {
        return List.copyOf(sources.values());
    }
}
