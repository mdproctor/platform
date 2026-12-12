package io.casehub.platform.nlp.intent;

import jakarta.enterprise.context.ApplicationScoped;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

@ApplicationScoped
public class IntentMetrics {

    private final ConcurrentHashMap<String, NamespaceCounters> counters = new ConcurrentHashMap<>();

    public void recordPromotion(String namespace) {
        countersFor(namespace).promotions.incrementAndGet();
    }

    public void recordRejection(String namespace) {
        countersFor(namespace).rejections.incrementAndGet();
    }

    public void recordMechanicalResolve(String namespace) {
        countersFor(namespace).mechanicalResolves.incrementAndGet();
    }

    public void recordLlmFallthrough(String namespace) {
        countersFor(namespace).llmFallthroughs.incrementAndGet();
    }

    public Map<String, Object> snapshot(String namespace) {
        NamespaceCounters nc = counters.get(namespace);
        if (nc == null) return Map.of();
        return Map.of(
                "mechanicalResolves", nc.mechanicalResolves.get(),
                "llmFallthroughs", nc.llmFallthroughs.get(),
                "promotions", nc.promotions.get(),
                "rejections", nc.rejections.get());
    }

    public Set<String> namespaces() {
        return Set.copyOf(counters.keySet());
    }

    private NamespaceCounters countersFor(String namespace) {
        return counters.computeIfAbsent(namespace, k -> new NamespaceCounters());
    }

    private static class NamespaceCounters {
        final AtomicLong mechanicalResolves = new AtomicLong();
        final AtomicLong llmFallthroughs = new AtomicLong();
        final AtomicLong promotions = new AtomicLong();
        final AtomicLong rejections = new AtomicLong();
    }
}
