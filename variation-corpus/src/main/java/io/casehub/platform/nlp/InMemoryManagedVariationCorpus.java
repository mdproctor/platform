package io.casehub.platform.nlp;

import io.casehub.platform.api.nlp.ManagedVariationCorpus;
import io.casehub.platform.api.nlp.VariationHitStats;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

public class InMemoryManagedVariationCorpus implements ManagedVariationCorpus {

    private final    ConcurrentHashMap<String, Set<String>> canonicalToVariations = new ConcurrentHashMap<>();
    private final    ConcurrentHashMap<String, HitRecord>   surfaceToRecord       = new ConcurrentHashMap<>();
    private final    java.time.Clock                        clock;
    private final    AtomicLong                             totalHitsCounter      = new AtomicLong();
    private volatile Instant                                lastUpdated;
    private final    ConcurrentHashMap<String, ConcurrentHashMap<String, java.util.Map<String, String>>> canonicalToTemplates = new ConcurrentHashMap<>();


    public InMemoryManagedVariationCorpus() {
        this(java.time.Clock.systemUTC());
    }

    public InMemoryManagedVariationCorpus(java.time.Clock clock) {
        this.clock = java.util.Objects.requireNonNull(clock, "clock");
    }

    @Override
    public Optional<String> lookup(String surfaceForm) {
        HitRecord record = surfaceToRecord.get(surfaceForm);
        if (record != null) {
            record.hitCount.incrementAndGet();
            record.lastHitAt.set(clock.instant());
            totalHitsCounter.incrementAndGet();
            return Optional.of(record.canonical);
        }
        if (canonicalToVariations.containsKey(surfaceForm)) {
            HitRecord canonicalRecord = surfaceToRecord.get(surfaceForm);
            if (canonicalRecord != null) {
                canonicalRecord.hitCount.incrementAndGet();
                canonicalRecord.lastHitAt.set(clock.instant());
                totalHitsCounter.incrementAndGet();
            }
            return Optional.of(surfaceForm);
        }
        return Optional.empty();
    }

    @Override
    public void register(String canonical, Set<String> variations) {
        register(canonical, variations, "UNKNOWN");
    }

    @Override
    public void register(String canonical, Set<String> variations, String source) {
        Instant now = clock.instant();
        canonicalToVariations.merge(canonical, new HashSet<>(variations), (existing, incoming) -> {
            synchronized (existing) {
                existing.addAll(incoming);
            }
            return existing;
        });
        surfaceToRecord.computeIfAbsent(canonical, k -> new HitRecord(canonical, now, source));
        for (String v : variations) {
            surfaceToRecord.computeIfAbsent(v, k -> new HitRecord(canonical, now, source));
        }
        lastUpdated = now;
    }


    @Override
    public Set<String> variationsOf(String canonical) {
        Set<String> vars = canonicalToVariations.get(canonical);
        if (vars == null) {return Set.of();}
        synchronized (vars) {
            return Set.copyOf(vars);
        }
    }

    @Override
    public int size() {
        return canonicalToVariations.size();
    }

    @Override
    public boolean remove(String canonical, String surfaceForm) {
        Set<String> vars = canonicalToVariations.get(canonical);
        if (vars == null) {return false;}
        boolean removed;
        synchronized (vars) {
            removed = vars.remove(surfaceForm);
        }
        if (removed) {
            HitRecord record = surfaceToRecord.remove(surfaceForm);
            if (record != null) {
                totalHitsCounter.addAndGet(-record.hitCount.get());
            }
            lastUpdated = clock.instant();
        }
        return removed;
    }

    @Override
    public boolean removeCanonical(String canonical) {
        Set<String> vars = canonicalToVariations.remove(canonical);
        if (vars == null) {return false;}
        HitRecord canonicalRecord = surfaceToRecord.remove(canonical);
        if (canonicalRecord != null) {
            totalHitsCounter.addAndGet(-canonicalRecord.hitCount.get());
        }
        synchronized (vars) {
            for (String v : vars) {
                HitRecord record = surfaceToRecord.remove(v);
                if (record != null) {
                    totalHitsCounter.addAndGet(-record.hitCount.get());
                }
            }
        }
        lastUpdated = clock.instant();
        return true;
    }

    @Override
    public Set<String> allCanonicals() {
        var all = new java.util.HashSet<>(canonicalToVariations.keySet());
        all.addAll(canonicalToTemplates.keySet());
        return Set.copyOf(all);
    }

    @Override
    public Set<String> search(String query) {
        String      lowerQuery = query.toLowerCase();
        Set<String> results    = new HashSet<>();
        for (String canonical : canonicalToVariations.keySet()) {
            if (canonical.toLowerCase().contains(lowerQuery)) {
                results.add(canonical);
            }
        }
        for (var entry : surfaceToRecord.entrySet()) {
            if (entry.getKey().toLowerCase().contains(lowerQuery)) {
                results.add(entry.getKey());
            }
        }
        return results;
    }

    @Override
    public Instant lastUpdated() {
        return lastUpdated;
    }

    @Override
    public List<VariationHitStats> hitStats(String canonical) {
        Set<String> vars = canonicalToVariations.get(canonical);
        if (vars == null) {
            HitRecord canonicalRecord = surfaceToRecord.get(canonical);
            if (canonicalRecord != null) {
                return List.of(toStats(canonical, canonicalRecord));
            }
            return List.of();
        }
        List<VariationHitStats> result          = new java.util.ArrayList<>();
        HitRecord               canonicalRecord = surfaceToRecord.get(canonical);
        if (canonicalRecord != null) {
            result.add(toStats(canonical, canonicalRecord));
        }
        synchronized (vars) {
            for (String v : vars) {
                HitRecord record = surfaceToRecord.get(v);
                if (record != null) {
                    result.add(toStats(v, record));
                }
            }
        }
        return result;
    }

    public long totalHits() {
        return totalHitsCounter.get();
    }

    @Override
    public void registerTemplate(String canonical, String templatePattern,
                                 java.util.Map<String, String> fieldTypes) {
        canonicalToTemplates.computeIfAbsent(canonical, k -> new ConcurrentHashMap<>())
                            .putIfAbsent(templatePattern, java.util.Map.copyOf(fieldTypes));
        lastUpdated = clock.instant();
    }

    @Override
    public Set<String> allTemplates(String canonical) {
        var templates = canonicalToTemplates.get(canonical);
        return templates == null ? Set.of() : Set.copyOf(templates.keySet());
    }

    @Override
    public java.util.List<io.casehub.platform.api.nlp.TemplateDetail> templateDetailsOf(String canonical) {
        var templates = canonicalToTemplates.get(canonical);
        if (templates == null) {return java.util.List.of();}
        return templates.entrySet().stream()
                        .map(e -> new io.casehub.platform.api.nlp.TemplateDetail(canonical, e.getKey(), e.getValue()))
                        .toList();
    }

    @Override
    public boolean removeTemplate(String canonical, String templatePattern) {
        var templates = canonicalToTemplates.get(canonical);
        if (templates == null) {return false;}
        boolean removed = templates.remove(templatePattern) != null;
        if (removed) {lastUpdated = clock.instant();}
        return removed;
    }


    private static VariationHitStats toStats(String surfaceForm, HitRecord record) {
        return new VariationHitStats(surfaceForm, record.canonical,
                                     record.hitCount.get(), record.lastHitAt.get(), record.registeredAt, record.source);
    }

    private static class HitRecord {
        final String                   canonical;
        final AtomicLong               hitCount  = new AtomicLong();
        final AtomicReference<Instant> lastHitAt = new AtomicReference<>();
        final Instant                  registeredAt;
        final String                   source;

        HitRecord(String canonical, Instant registeredAt, String source) {
            this.canonical    = canonical;
            this.registeredAt = registeredAt;
            this.source       = source;
        }
    }
}
