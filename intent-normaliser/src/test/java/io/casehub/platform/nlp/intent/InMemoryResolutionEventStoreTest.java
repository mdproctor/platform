package io.casehub.platform.nlp.intent;

import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.*;

class InMemoryResolutionEventStoreTest {

    @Test
    void appendAndQueryByNamespace() {
        var store = new InMemoryResolutionEventStore();
        var event = new ResolutionEvent("e1", "home", "t1", "user1",
            "turn on lights", ResolutionOutcome.RESOLVED, "lights.on", Instant.now());
        store.append(event);

        var results = store.query(ResolutionEventQuery.builder()
            .namespace("home").tenancyId("t1").build());
        assertEquals(1, results.size());
        assertEquals("lights.on", results.get(0).intentName());
    }

    @Test
    void queryFiltersByOutcome() {
        var store = new InMemoryResolutionEventStore();
        var now = Instant.now();
        store.append(new ResolutionEvent("e1", "home", "t1", "u1", "lights on",
            ResolutionOutcome.RESOLVED, "lights.on", now));
        store.append(new ResolutionEvent("e2", "home", "t1", "u1", "do something",
            ResolutionOutcome.UNRESOLVED, null, now.plusSeconds(1)));

        var resolved = store.query(ResolutionEventQuery.builder()
            .namespace("home").tenancyId("t1")
            .outcomes(Set.of(ResolutionOutcome.RESOLVED)).build());
        assertEquals(1, resolved.size());
        assertEquals("lights.on", resolved.get(0).intentName());
    }

    @Test
    void queryFiltersByTimeRange() {
        var store = new InMemoryResolutionEventStore();
        var t1 = Instant.parse("2026-12-01T00:00:00Z");
        var t2 = Instant.parse("2026-12-02T00:00:00Z");
        var t3 = Instant.parse("2026-12-03T00:00:00Z");
        store.append(new ResolutionEvent("e1", "home", "t1", "u1", "a",
            ResolutionOutcome.RESOLVED, "a", t1));
        store.append(new ResolutionEvent("e2", "home", "t1", "u1", "b",
            ResolutionOutcome.RESOLVED, "b", t2));
        store.append(new ResolutionEvent("e3", "home", "t1", "u1", "c",
            ResolutionOutcome.RESOLVED, "c", t3));

        var results = store.query(ResolutionEventQuery.builder()
            .namespace("home").tenancyId("t1")
            .after(t2).build());
        assertEquals(2, results.size());
    }

    @Test
    void watermarkPersistsAndRecovers() {
        var store = new InMemoryResolutionEventStore();
        assertTrue(store.watermark().isEmpty());
        var mark = Instant.now();
        store.updateWatermark(mark);
        assertEquals(mark, store.watermark().orElseThrow());
    }

    @Test
    void appendBatchAddsAllEvents() {
        var store = new InMemoryResolutionEventStore();
        var now = Instant.now();
        var batch = List.of(
            new ResolutionEvent("e1", "home", "t1", "u1", "a",
                ResolutionOutcome.RESOLVED, "a", now),
            new ResolutionEvent("e2", "home", "t1", "u1", "b",
                ResolutionOutcome.RESOLVED, "b", now.plusSeconds(1)));
        store.appendBatch(batch);

        var results = store.query(ResolutionEventQuery.builder()
            .namespace("home").tenancyId("t1").build());
        assertEquals(2, results.size());
    }

    @Test
    void queryIsolatesByTenancy() {
        var store = new InMemoryResolutionEventStore();
        var now = Instant.now();
        store.append(new ResolutionEvent("e1", "home", "t1", "u1", "a",
            ResolutionOutcome.RESOLVED, "a", now));
        store.append(new ResolutionEvent("e2", "home", "t2", "u2", "b",
            ResolutionOutcome.RESOLVED, "b", now));

        var t1Results = store.query(ResolutionEventQuery.builder()
            .namespace("home").tenancyId("t1").build());
        assertEquals(1, t1Results.size());
        assertEquals("a", t1Results.get(0).intentName());
    }
}
