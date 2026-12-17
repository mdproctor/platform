package io.casehub.platform.nlp.intent;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface ResolutionEventStore {
    void append(ResolutionEvent event);
    void appendBatch(List<ResolutionEvent> events);
    List<ResolutionEvent> query(ResolutionEventQuery query);
    Optional<Instant> watermark();
    void updateWatermark(Instant timestamp);
}
