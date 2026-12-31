package io.casehub.platform.nlp.intent;

import jakarta.enterprise.context.ApplicationScoped;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

@ApplicationScoped
public class IntentMetrics {

    private final ConcurrentHashMap<String, NamespaceCounters> counters = new ConcurrentHashMap<>();

    public void recordCorpusHit(String namespace) {
        countersFor(namespace).corpusHits.incrementAndGet();
    }

    public void recordStructuralHit(String namespace) {
        countersFor(namespace).structuralHits.incrementAndGet();
    }

    public void recordAmbiguous(String namespace) {
        countersFor(namespace).ambiguous.incrementAndGet();
    }

    public void recordUnresolved(String namespace) {
        countersFor(namespace).unresolved.incrementAndGet();
    }

    public void recordPromotion(String namespace) {
        countersFor(namespace).promotions.incrementAndGet();
    }

    public void recordRejection(String namespace) {
        countersFor(namespace).rejections.incrementAndGet();
    }

    public Map<String, Object> snapshot(String namespace) {
        NamespaceCounters nc = counters.get(namespace);
        if (nc == null) {return Map.of();}

        long corpus     = nc.corpusHits.get();
        long structural = nc.structuralHits.get();
        long ambig      = nc.ambiguous.get();
        long unres      = nc.unresolved.get();
        long total      = corpus + structural + ambig + unres;
        long resolved   = corpus + structural;

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("corpusHits", corpus);
        result.put("structuralHits", structural);
        result.put("ambiguous", ambig);
        result.put("unresolved", unres);
        result.put("promotions", nc.promotions.get());
        result.put("rejections", nc.rejections.get());
        result.put("missRate", total == 0 ? 0.0 : (double) unres / total);
        result.put("ambiguousRate", total == 0 ? 0.0 : (double) ambig / total);
        result.put("corpusCoverage", resolved == 0 ? 0.0 : (double) corpus / resolved);
        return result;
    }

    public void recordTemplateRegistration(String namespace) {
        countersFor(namespace).templateRegistrations.incrementAndGet();
    }

    public void recordTemplateMatch(String namespace) {
        countersFor(namespace).templateMatches.incrementAndGet();
    }

    public double coverageScore(String namespace) {
        NamespaceCounters nc = counters.get(namespace);
        long mechanical = nc == null ? 0 : nc.corpusHits.get() + nc.structuralHits.get() + nc.templateMatches.get();
        long total = mechanical + (nc == null ? 0 : nc.ambiguous.get() + nc.unresolved.get());
        return total == 0 ? 1.0 : (double) mechanical / total;
    }

    public Set<String> namespaces() {
        return Set.copyOf(counters.keySet());
    }

    private NamespaceCounters countersFor(String namespace) {
        return counters.computeIfAbsent(namespace, k -> new NamespaceCounters());
    }

    private static class NamespaceCounters {
        final AtomicLong corpusHits     = new AtomicLong();
        final AtomicLong structuralHits = new AtomicLong();
        final AtomicLong ambiguous      = new AtomicLong();
        final AtomicLong unresolved     = new AtomicLong();
        final AtomicLong promotions     = new AtomicLong();
        final AtomicLong rejections     = new AtomicLong();
        final AtomicLong templateRegistrations = new AtomicLong();
        final AtomicLong templateMatches = new AtomicLong();
    }
}
