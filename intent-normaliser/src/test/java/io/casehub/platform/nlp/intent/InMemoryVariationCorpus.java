package io.casehub.platform.nlp.intent;

import io.casehub.platform.api.nlp.ManagedVariationCorpus;

import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

class InMemoryVariationCorpus implements ManagedVariationCorpus {

    private final Map<String, Set<String>> entries = new HashMap<>();
    private Instant lastUpdated = Instant.now();

    @Override
    public Optional<String> lookup(String surfaceForm) {
        for (var entry : entries.entrySet()) {
            if (entry.getKey().equals(surfaceForm) || entry.getValue().contains(surfaceForm)) {
                return Optional.of(entry.getKey());
            }
        }
        return Optional.empty();
    }

    @Override
    public void register(String canonical, Set<String> variations) {
        entries.computeIfAbsent(canonical, k -> new HashSet<>()).addAll(variations);
        lastUpdated = Instant.now();
    }

    @Override
    public Set<String> variationsOf(String canonical) {
        return Set.copyOf(entries.getOrDefault(canonical, Set.of()));
    }

    @Override
    public int size() {
        return entries.size();
    }

    @Override
    public boolean remove(String canonical, String surfaceForm) {
        var vars = entries.get(canonical);
        return vars != null && vars.remove(surfaceForm);
    }

    @Override
    public boolean removeCanonical(String canonical) {
        return entries.remove(canonical) != null;
    }

    @Override
    public Set<String> allCanonicals() {
        return Set.copyOf(entries.keySet());
    }

    @Override
    public Set<String> search(String query) {
        return entries.keySet().stream()
                .filter(k -> k.contains(query))
                .collect(Collectors.toSet());
    }

    @Override
    public Instant lastUpdated() {
        return lastUpdated;
    }
}
