package io.casehub.platform.nlp.intent;

import io.casehub.platform.api.nlp.CompositionMode;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CorpusCoOccurrenceAnalyserTest {

    @Test
    void discoversCoOccurringPairAcrossSessions() {
        var eventStore = new InMemoryResolutionEventStore();
        var graphStore = new InMemoryCompositionGraphStore();
        var analyser = new CorpusCoOccurrenceAnalyser(eventStore, graphStore, 300, 2, 0.1);

        var base = Instant.parse("2026-12-01T00:00:00Z");
        int eid = 0;
        // 5 sessions with lights+door (from different users)
        for (int i = 0; i < 5; i++) {
            var t = base.plusSeconds(i * 1000);
            eventStore.append(new ResolutionEvent("e" + eid++, "home", "t1",
                "user" + i, "lights on", ResolutionOutcome.RESOLVED, "lights.on", t));
            eventStore.append(new ResolutionEvent("e" + eid++, "home", "t1",
                "user" + i, "lock door", ResolutionOutcome.RESOLVED, "door.lock", t.plusSeconds(10)));
        }
        // 3 sessions with weather+thermostat (no lights or door — different users)
        for (int i = 5; i < 8; i++) {
            var t = base.plusSeconds(i * 1000);
            eventStore.append(new ResolutionEvent("e" + eid++, "home", "t1",
                "user" + i, "weather", ResolutionOutcome.RESOLVED, "weather.check", t));
            eventStore.append(new ResolutionEvent("e" + eid++, "home", "t1",
                "user" + i, "thermostat", ResolutionOutcome.RESOLVED, "thermostat.set", t.plusSeconds(10)));
        }

        analyser.analyse("home", "t1");

        var candidates = graphStore.findByComponent("lights.on", "home", "t1");
        var doorCandidate = candidates.stream()
            .filter(c -> c.components().stream().anyMatch(comp -> comp.intentName().equals("door.lock")))
            .findFirst();
        assertTrue(doorCandidate.isPresent());
        assertEquals(CompositionMode.UNORDERED, doorCandidate.get().mode());
        assertTrue(doorCandidate.get().observationSources().contains(ObservationSource.CORPUS_ANALYSED));
        assertNotNull(doorCandidate.get().scores().corpusNpmi());
    }

    @Test
    void sessionSplitsOnInactivityGap() {
        var eventStore = new InMemoryResolutionEventStore();
        var graphStore = new InMemoryCompositionGraphStore();
        var analyser = new CorpusCoOccurrenceAnalyser(eventStore, graphStore, 60, 1, -1.0);

        var t = Instant.parse("2026-12-01T00:00:00Z");
        eventStore.append(new ResolutionEvent("e1", "home", "t1", "user1",
            "a", ResolutionOutcome.RESOLVED, "a", t));
        eventStore.append(new ResolutionEvent("e2", "home", "t1", "user1",
            "b", ResolutionOutcome.RESOLVED, "b", t.plusSeconds(10)));
        eventStore.append(new ResolutionEvent("e3", "home", "t1", "user1",
            "c", ResolutionOutcome.RESOLVED, "c", t.plusSeconds(130)));
        eventStore.append(new ResolutionEvent("e4", "home", "t1", "user1",
            "d", ResolutionOutcome.RESOLVED, "d", t.plusSeconds(140)));

        var sessions = analyser.reconstructSessions(
            eventStore.query(ResolutionEventQuery.builder()
                .namespace("home").tenancyId("t1")
                .outcomes(Set.of(ResolutionOutcome.RESOLVED)).build()));
        assertEquals(2, sessions.size());
    }

    @Test
    void singleIntentSessionsDiscarded() {
        var eventStore = new InMemoryResolutionEventStore();
        var graphStore = new InMemoryCompositionGraphStore();
        var analyser = new CorpusCoOccurrenceAnalyser(eventStore, graphStore, 300, 1, -1.0);

        var t = Instant.parse("2026-12-01T00:00:00Z");
        eventStore.append(new ResolutionEvent("e1", "home", "t1", "user1",
            "a", ResolutionOutcome.RESOLVED, "a", t));

        var sessions = analyser.reconstructSessions(
            eventStore.query(ResolutionEventQuery.builder()
                .namespace("home").tenancyId("t1")
                .outcomes(Set.of(ResolutionOutcome.RESOLVED)).build()));
        assertTrue(sessions.isEmpty());
    }

    @Test
    void reinforcesExistingSessionReportedCandidate() {
        var eventStore = new InMemoryResolutionEventStore();
        var graphStore = new InMemoryCompositionGraphStore();

        graphStore.recordObservation("home", "t1",
            List.of(new ComponentRef("a", 0), new ComponentRef("b", 1)),
            CompositionMode.SEQUENTIAL, ObservationSource.SESSION_REPORTED);

        var analyser = new CorpusCoOccurrenceAnalyser(eventStore, graphStore, 300, 2, 0.0);

        var t = Instant.parse("2026-12-01T00:00:00Z");
        int eid = 0;
        // 5 sessions with a+b, 3 sessions with c+d (disjoint, so a+b NPMI is well-defined)
        for (int i = 0; i < 5; i++) {
            var base = t.plusSeconds(i * 1000);
            eventStore.append(new ResolutionEvent("e" + eid++, "home", "t1",
                "user" + i, "a", ResolutionOutcome.RESOLVED, "a", base));
            eventStore.append(new ResolutionEvent("e" + eid++, "home", "t1",
                "user" + i, "b", ResolutionOutcome.RESOLVED, "b", base.plusSeconds(10)));
        }
        for (int i = 5; i < 8; i++) {
            var base = t.plusSeconds(i * 1000);
            eventStore.append(new ResolutionEvent("e" + eid++, "home", "t1",
                "user" + i, "c", ResolutionOutcome.RESOLVED, "c", base));
            eventStore.append(new ResolutionEvent("e" + eid++, "home", "t1",
                "user" + i, "d", ResolutionOutcome.RESOLVED, "d", base.plusSeconds(10)));
        }

        analyser.analyse("home", "t1");

        // Should reinforce the SEQUENTIAL candidate, NOT create a new UNORDERED one
        var candidates = graphStore.findByComponent("a", "home", "t1");
        var abCandidate = candidates.stream()
            .filter(c -> c.components().stream().anyMatch(comp -> comp.intentName().equals("b")))
            .findFirst();
        assertTrue(abCandidate.isPresent());
        assertEquals(CompositionMode.SEQUENTIAL, abCandidate.get().mode());
        assertTrue(abCandidate.get().observationSources().contains(ObservationSource.CORPUS_ANALYSED));
        assertTrue(abCandidate.get().observationSources().contains(ObservationSource.SESSION_REPORTED));
    }

    @Test
    void belowMinCoOccurrenceIgnored() {
        var eventStore = new InMemoryResolutionEventStore();
        var graphStore = new InMemoryCompositionGraphStore();
        var analyser = new CorpusCoOccurrenceAnalyser(eventStore, graphStore, 300, 5, 0.0);

        var t = Instant.parse("2026-12-01T00:00:00Z");
        for (int i = 0; i < 2; i++) {
            var base = t.plusSeconds(i * 1000);
            eventStore.append(new ResolutionEvent("e" + (i * 2), "home", "t1",
                "user" + i, "a", ResolutionOutcome.RESOLVED, "a", base));
            eventStore.append(new ResolutionEvent("e" + (i * 2 + 1), "home", "t1",
                "user" + i, "b", ResolutionOutcome.RESOLVED, "b", base.plusSeconds(10)));
        }

        analyser.analyse("home", "t1");

        var candidates = graphStore.findByComponent("a", "home", "t1");
        assertTrue(candidates.isEmpty());
    }

    @Test
    void repeatedAnalysisDoesNotInflateFrequency() {
        var eventStore = new InMemoryResolutionEventStore();
        var graphStore = new InMemoryCompositionGraphStore();
        var analyser   = new CorpusCoOccurrenceAnalyser(eventStore, graphStore, 300, 2, 0.1);

        var base = Instant.parse("2026-12-01T00:00:00Z");
        int eid  = 0;
        for (int i = 0; i < 5; i++) {
            var t = base.plusSeconds(i * 1000);
            eventStore.append(new ResolutionEvent("e" + eid++, "home", "t1",
                                                  "user" + i, "lights on", ResolutionOutcome.RESOLVED, "lights.on", t));
            eventStore.append(new ResolutionEvent("e" + eid++, "home", "t1",
                                                  "user" + i, "lock door", ResolutionOutcome.RESOLVED, "door.lock", t.plusSeconds(10)));
        }
        for (int i = 5; i < 8; i++) {
            var t = base.plusSeconds(i * 1000);
            eventStore.append(new ResolutionEvent("e" + eid++, "home", "t1",
                                                  "user" + i, "weather", ResolutionOutcome.RESOLVED, "weather.check", t));
            eventStore.append(new ResolutionEvent("e" + eid++, "home", "t1",
                                                  "user" + i, "thermostat", ResolutionOutcome.RESOLVED, "thermostat.set", t.plusSeconds(10)));
        }

        analyser.analyse("home", "t1");
        analyser.analyse("home", "t1");
        analyser.analyse("home", "t1");

        var candidates = graphStore.findByComponent("lights.on", "home", "t1");
        var doorCandidate = candidates.stream()
                                      .filter(c -> c.components().stream().anyMatch(comp -> comp.intentName().equals("door.lock")))
                                      .findFirst()
                                      .orElseThrow();

        assertEquals(0, doorCandidate.scores().frequency(),
                     "Corpus-only candidates should have frequency=0 regardless of analysis runs");
    }

    @Test
    void sessionReportedFrequencyPreservedAfterCorpusAnalysis() {
        var eventStore = new InMemoryResolutionEventStore();
        var graphStore = new InMemoryCompositionGraphStore();

        graphStore.recordObservation("home", "t1",
                                     List.of(new ComponentRef("a", 0), new ComponentRef("b", 1)),
                                     CompositionMode.SEQUENTIAL, ObservationSource.SESSION_REPORTED);
        graphStore.recordObservation("home", "t1",
                                     List.of(new ComponentRef("a", 0), new ComponentRef("b", 1)),
                                     CompositionMode.SEQUENTIAL, ObservationSource.SESSION_REPORTED);

        var analyser = new CorpusCoOccurrenceAnalyser(eventStore, graphStore, 300, 2, 0.0);

        var t   = Instant.parse("2026-12-01T00:00:00Z");
        int eid = 0;
        for (int i = 0; i < 5; i++) {
            var base = t.plusSeconds(i * 1000);
            eventStore.append(new ResolutionEvent("e" + eid++, "home", "t1",
                                                  "user" + i, "a", ResolutionOutcome.RESOLVED, "a", base));
            eventStore.append(new ResolutionEvent("e" + eid++, "home", "t1",
                                                  "user" + i, "b", ResolutionOutcome.RESOLVED, "b", base.plusSeconds(10)));
        }
        for (int i = 5; i < 8; i++) {
            var base = t.plusSeconds(i * 1000);
            eventStore.append(new ResolutionEvent("e" + eid++, "home", "t1",
                                                  "user" + i, "c", ResolutionOutcome.RESOLVED, "c", base));
            eventStore.append(new ResolutionEvent("e" + eid++, "home", "t1",
                                                  "user" + i, "d", ResolutionOutcome.RESOLVED, "d", base.plusSeconds(10)));
        }

        analyser.analyse("home", "t1");
        analyser.analyse("home", "t1");
        analyser.analyse("home", "t1");

        var candidates = graphStore.findByComponent("a", "home", "t1");
        var abCandidate = candidates.stream()
                                    .filter(c -> c.components().stream().anyMatch(comp -> comp.intentName().equals("b")))
                                    .findFirst()
                                    .orElseThrow();

        assertEquals(2, abCandidate.scores().frequency(),
                     "Session-reported frequency should be preserved, not inflated by corpus analysis");
    }


    @Test
    void belowNpmiThresholdIgnored() {
        var eventStore = new InMemoryResolutionEventStore();
        var graphStore = new InMemoryCompositionGraphStore();
        var analyser = new CorpusCoOccurrenceAnalyser(eventStore, graphStore, 300, 1, 0.8);

        var t = Instant.parse("2026-12-01T00:00:00Z");
        int eid = 0;
        // 10 sessions: a appears in all 10, b appears in only 3 (with a)
        // P(a) = 1.0, P(b) = 0.3, P(a,b) = 0.3 → low NPMI
        for (int i = 0; i < 10; i++) {
            var base = t.plusSeconds(i * 1000);
            eventStore.append(new ResolutionEvent("e" + eid++, "home", "t1",
                "user" + i, "a", ResolutionOutcome.RESOLVED, "a", base));
            eventStore.append(new ResolutionEvent("e" + eid++, "home", "t1",
                "user" + i, "c", ResolutionOutcome.RESOLVED, "c", base.plusSeconds(10)));
            if (i < 3) {
                eventStore.append(new ResolutionEvent("e" + eid++, "home", "t1",
                    "user" + i, "b", ResolutionOutcome.RESOLVED, "b", base.plusSeconds(20)));
            }
        }

        analyser.analyse("home", "t1");

        // a+b should NOT be a candidate (NPMI too low for threshold 0.8)
        var candidates = graphStore.findByComponent("b", "home", "t1");
        assertTrue(candidates.isEmpty(), "a+b pair should be below NPMI threshold");
    }
}
