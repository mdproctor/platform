package io.casehub.platform.nlp.intent;

import io.casehub.platform.api.identity.CurrentPrincipal;
import io.casehub.platform.api.nlp.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class ResolutionEventRecorderTest {

    private InMemoryResolutionEventStore store;
    private CurrentPrincipal principal;

    @BeforeEach
    void setUp() {
        store = new InMemoryResolutionEventStore();
        principal = new CurrentPrincipal() {
            @Override public String actorId() { return "user1"; }
            @Override public Set<String> groups() { return Set.of(); }
            @Override public String tenancyId() { return "tenant1"; }
            @Override public boolean isCrossTenantAdmin() { return false; }
        };
    }

    @Test
    void recordsResolvedOutcome() {
        IntentNormaliser delegate = (text, ns) ->
            new IntentResolution.Resolved(
                new AtomicIntent("lights.on", ns, Set.of()),
                ConfidenceScore.of(0.9, 0.8, 0.5), Map.of());
        var recorder = new ResolutionEventRecorder(delegate, store, principal, true);

        recorder.resolve("turn on the lights", "home");

        var events = store.query(ResolutionEventQuery.builder()
            .namespace("home").tenancyId("tenant1").build());
        assertEquals(1, events.size());
        assertEquals(ResolutionOutcome.RESOLVED, events.get(0).outcome());
        assertEquals("lights.on", events.get(0).intentName());
        assertEquals("user1", events.get(0).principalId());
    }

    @Test
    void recordsComposedAsPerClauseEvents() {
        IntentNormaliser delegate = (text, ns) ->
            new IntentResolution.Composed(List.of(
                new ClauseResolution("turn on lights",
                    new IntentResolution.Resolved(
                        new AtomicIntent("lights.on", ns, Set.of()),
                        ConfidenceScore.of(0.9, 0.8, 0.5), Map.of())),
                new ClauseResolution("lock the door",
                    new IntentResolution.Resolved(
                        new AtomicIntent("door.lock", ns, Set.of()),
                        ConfidenceScore.of(0.9, 0.8, 0.5), Map.of()))
            ), CompositionMode.SEQUENTIAL);
        var recorder = new ResolutionEventRecorder(delegate, store, principal, true);

        recorder.resolve("turn on lights and lock the door", "home");

        var events = store.query(ResolutionEventQuery.builder()
            .namespace("home").tenancyId("tenant1").build());
        assertEquals(2, events.size());
        assertEquals("lights.on", events.get(0).intentName());
        assertEquals("door.lock", events.get(1).intentName());
    }

    @Test
    void recordsUnresolvedWithNullIntentName() {
        IntentNormaliser delegate = (text, ns) ->
            new IntentResolution.Unresolved(text);
        var recorder = new ResolutionEventRecorder(delegate, store, principal, true);

        recorder.resolve("do something weird", "home");

        var events = store.query(ResolutionEventQuery.builder()
            .namespace("home").tenancyId("tenant1").build());
        assertEquals(1, events.size());
        assertEquals(ResolutionOutcome.UNRESOLVED, events.get(0).outcome());
        assertNull(events.get(0).intentName());
    }

    @Test
    void recordsOutOfScope() {
        IntentNormaliser delegate = (text, ns) ->
            new IntentResolution.OutOfScope(text, "not in namespace");
        var recorder = new ResolutionEventRecorder(delegate, store, principal, true);

        recorder.resolve("what is the meaning of life", "home");

        var events = store.query(ResolutionEventQuery.builder()
            .namespace("home").tenancyId("tenant1").build());
        assertEquals(1, events.size());
        assertEquals(ResolutionOutcome.OUT_OF_SCOPE, events.get(0).outcome());
    }

    @Test
    void disabledDoesNotRecord() {
        IntentNormaliser delegate = (text, ns) ->
            new IntentResolution.Resolved(
                new AtomicIntent("lights.on", ns, Set.of()),
                ConfidenceScore.of(0.9, 0.8, 0.5), Map.of());
        var recorder = new ResolutionEventRecorder(delegate, store, principal, false);

        recorder.resolve("turn on the lights", "home");

        var events = store.query(ResolutionEventQuery.builder()
            .namespace("home").tenancyId("tenant1").build());
        assertTrue(events.isEmpty());
    }

    @Test
    void delegateResultPassedThrough() {
        var expected = new IntentResolution.Resolved(
            new AtomicIntent("lights.on", "home", Set.of()),
            ConfidenceScore.of(0.9, 0.8, 0.5), Map.of());
        IntentNormaliser delegate = (text, ns) -> expected;
        var recorder = new ResolutionEventRecorder(delegate, store, principal, true);

        IntentResolution result = recorder.resolve("turn on the lights", "home");
        assertSame(expected, result);
    }
}
