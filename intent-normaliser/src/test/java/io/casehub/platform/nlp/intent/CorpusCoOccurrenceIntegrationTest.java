package io.casehub.platform.nlp.intent;

import io.casehub.platform.api.identity.CurrentPrincipal;
import io.casehub.platform.api.nlp.*;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class CorpusCoOccurrenceIntegrationTest {

    @Test
    void endToEndResolveToCorpusCandidate() {
        var eventStore = new InMemoryResolutionEventStore();
        var graphStore = new InMemoryCompositionGraphStore();

        IntentNormaliser base = (text, ns) -> switch (text) {
            case "turn on lights" -> new IntentResolution.Resolved(
                new AtomicIntent("lights.on", ns, Set.of()),
                ConfidenceScore.of(0.95, 0.8, 0.5), Map.of());
            case "lock the door" -> new IntentResolution.Resolved(
                new AtomicIntent("door.lock", ns, Set.of()),
                ConfidenceScore.of(0.90, 0.8, 0.5), Map.of());
            case "check weather" -> new IntentResolution.Resolved(
                new AtomicIntent("weather.check", ns, Set.of()),
                ConfidenceScore.of(0.85, 0.8, 0.5), Map.of());
            case "set thermostat" -> new IntentResolution.Resolved(
                new AtomicIntent("thermostat.set", ns, Set.of()),
                ConfidenceScore.of(0.85, 0.8, 0.5), Map.of());
            default -> new IntentResolution.Unresolved(text);
        };

        // 5 users resolve lights + door together
        for (int i = 0; i < 5; i++) {
            var principal = testPrincipal("user" + i, "tenant1");
            var recorder = new ResolutionEventRecorder(base, eventStore, principal, true);
            recorder.resolve("turn on lights", "home");
            recorder.resolve("lock the door", "home");
        }

        // 3 sessions with completely different intents (no lights or door)
        for (int i = 5; i < 8; i++) {
            var principal = testPrincipal("user" + i, "tenant1");
            var recorder = new ResolutionEventRecorder(base, eventStore, principal, true);
            recorder.resolve("check weather", "home");
            recorder.resolve("set thermostat", "home");
        }

        var analyser = new CorpusCoOccurrenceAnalyser(eventStore, graphStore, 300, 3, 0.1);
        analyser.analyse("home", "tenant1");

        // lights.on + door.lock should be a candidate
        var candidates = graphStore.findByComponent("lights.on", "home", "tenant1");
        var doorCandidate = candidates.stream()
            .filter(c -> c.components().stream()
                .anyMatch(comp -> comp.intentName().equals("door.lock")))
            .findFirst();
        assertTrue(doorCandidate.isPresent(), "lights.on + door.lock should be discovered");
        assertTrue(doorCandidate.get().observationSources()
            .contains(ObservationSource.CORPUS_ANALYSED));
        assertNotNull(doorCandidate.get().scores().corpusNpmi());
        assertTrue(doorCandidate.get().scores().corpusNpmi() > 0,
            "NPMI should be positive for strongly co-occurring pair");

        // weather.check should NOT co-occur with lights/door (different sessions)
        var weatherCandidates = graphStore.findByComponent(
            "weather.check", "home", "tenant1");
        var weatherDoorPair = weatherCandidates.stream()
            .filter(c -> c.components().stream()
                .anyMatch(comp -> comp.intentName().equals("door.lock")))
            .findFirst();
        assertTrue(weatherDoorPair.isEmpty(),
            "weather.check + door.lock should not be a candidate");
    }

    @Test
    void tenantIsolation() {
        var eventStore = new InMemoryResolutionEventStore();
        var graphStore = new InMemoryCompositionGraphStore();

        IntentNormaliser base = (text, ns) -> new IntentResolution.Resolved(
            new AtomicIntent(text, ns, Set.of()),
            ConfidenceScore.of(0.9, 0.8, 0.5), Map.of());

        // Tenant1: 5 users resolve a + b
        for (int i = 0; i < 5; i++) {
            var principal = testPrincipal("user" + i, "tenant1");
            var recorder = new ResolutionEventRecorder(base, eventStore, principal, true);
            recorder.resolve("a", "ns");
            recorder.resolve("b", "ns");
        }

        // Tenant2: 5 users resolve c + d (different intents)
        for (int i = 0; i < 5; i++) {
            var principal = testPrincipal("user" + i, "tenant2");
            var recorder = new ResolutionEventRecorder(base, eventStore, principal, true);
            recorder.resolve("c", "ns");
            recorder.resolve("d", "ns");
        }

        // Add noise sessions so NPMI is well-defined
        for (int i = 5; i < 8; i++) {
            var p1 = testPrincipal("user" + i, "tenant1");
            var r1 = new ResolutionEventRecorder(base, eventStore, p1, true);
            r1.resolve("x", "ns");
            r1.resolve("y", "ns");

            var p2 = testPrincipal("user" + i, "tenant2");
            var r2 = new ResolutionEventRecorder(base, eventStore, p2, true);
            r2.resolve("x", "ns");
            r2.resolve("y", "ns");
        }

        var analyser = new CorpusCoOccurrenceAnalyser(eventStore, graphStore, 300, 3, 0.1);
        analyser.analyse("ns", "tenant1");
        analyser.analyse("ns", "tenant2");

        // Tenant1 should have a+b, not c+d
        var t1candidates = graphStore.findByComponent("a", "ns", "tenant1");
        assertFalse(t1candidates.isEmpty());
        var t1cPair = graphStore.findByComponent("c", "ns", "tenant1");
        assertTrue(t1cPair.isEmpty());

        // Tenant2 should have c+d, not a+b
        var t2candidates = graphStore.findByComponent("c", "ns", "tenant2");
        assertFalse(t2candidates.isEmpty());
        var t2aPair = graphStore.findByComponent("a", "ns", "tenant2");
        assertTrue(t2aPair.isEmpty());
    }

    private static CurrentPrincipal testPrincipal(String actorId, String tenancyId) {
        return new CurrentPrincipal() {
            @Override public String actorId() { return actorId; }
            @Override public Set<String> groups() { return Set.of(); }
            @Override public String tenancyId() { return tenancyId; }
            @Override public boolean isCrossTenantAdmin() { return false; }
        };
    }
}
