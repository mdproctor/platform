package io.casehub.platform.nlp.intent;

import io.quarkus.arc.DefaultBean;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicReference;

@ApplicationScoped
@DefaultBean
public class InMemoryResolutionEventStore implements ResolutionEventStore {

    private final ConcurrentLinkedQueue<ResolutionEvent> events = new ConcurrentLinkedQueue<>();
    private final AtomicReference<Instant> watermarkRef = new AtomicReference<>();

    @Override
    public void append(ResolutionEvent event) {
        events.add(event);
    }

    @Override
    public void appendBatch(List<ResolutionEvent> batch) {
        events.addAll(batch);
    }

    @Override
    public List<ResolutionEvent> query(ResolutionEventQuery q) {
        return events.stream()
            .filter(e -> q.namespace() == null || e.namespace().equals(q.namespace()))
            .filter(e -> q.tenancyId() == null || e.tenancyId().equals(q.tenancyId()))
            .filter(e -> q.outcomes() == null || q.outcomes().contains(e.outcome()))
            .filter(e -> q.after() == null || !e.timestamp().isBefore(q.after()))
            .filter(e -> q.before() == null || e.timestamp().isBefore(q.before()))
            .limit(q.limit())
            .toList();
    }

    @Override
    public Optional<Instant> watermark() {
        return Optional.ofNullable(watermarkRef.get());
    }

    @Override
    public void updateWatermark(Instant timestamp) {
        watermarkRef.set(timestamp);
    }
}
