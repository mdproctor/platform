package io.casehub.platform.nlp.intent;

import io.casehub.platform.api.nlp.CompositionMode;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.List;
import static org.assertj.core.api.Assertions.*;

class DecaySchedulerTest {

    private final InMemoryCompositionGraphStore store = new InMemoryCompositionGraphStore();

    @Test
    void decayArchivesCandidatesBelowThreshold() {
        var components = List.of(new ComponentRef("a", 0), new ComponentRef("b", 1));
        String id = store.recordObservation("ns", "t1", components, CompositionMode.SEQUENTIAL, ObservationSource.SESSION_REPORTED);
        var lowScores = new CandidateScores(1, Instant.now(), 0.01, 0.1, 0.0,
            null, null, null, null, 0.05);
        store.updateScores(id, lowScores);

        var scheduler = new DecayScheduler(store, 0.5, 1000);
        scheduler.runDecay("ns", "t1");

        assertThat(store.findCandidate(id).get().state()).isEqualTo(CandidateState.ARCHIVED);
    }

    @Test
    void decayDoesNotArchiveAboveThreshold() {
        var components = List.of(new ComponentRef("a", 0), new ComponentRef("b", 1));
        String id = store.recordObservation("ns", "t1", components, CompositionMode.SEQUENTIAL, ObservationSource.SESSION_REPORTED);
        var highScores = new CandidateScores(100, Instant.now(), 80.0, 0.5, 1.0,
            null, null, null, null, 0.8);
        store.updateScores(id, highScores);

        var scheduler = new DecayScheduler(store, 0.1, 1000);
        scheduler.runDecay("ns", "t1");

        assertThat(store.findCandidate(id).get().state()).isEqualTo(CandidateState.ACTIVE);
    }

    @Test
    void decayDoesNotTouchPromotedCandidates() {
        var components = List.of(new ComponentRef("a", 0), new ComponentRef("b", 1));
        String id = store.recordObservation("ns", "t1", components, CompositionMode.SEQUENTIAL, ObservationSource.SESSION_REPORTED);
        var lowScores = new CandidateScores(1, Instant.now(), 0.01, 0.5, 1.0,
            null, null, null, null, 0.01);
        store.updateScores(id, lowScores);
        store.updateState(id, CandidateState.PROMOTED);

        var scheduler = new DecayScheduler(store, 0.1, 1000);
        scheduler.runDecay("ns", "t1");

        assertThat(store.findCandidate(id).get().state()).isEqualTo(CandidateState.PROMOTED);
    }

    @Test
    void decayDoesNotTouchRejectedCandidates() {
        var components = List.of(new ComponentRef("a", 0), new ComponentRef("b", 1));
        String id = store.recordObservation("ns", "t1", components, CompositionMode.SEQUENTIAL, ObservationSource.SESSION_REPORTED);
        var lowScores = new CandidateScores(1, Instant.now(), 0.01, 0.5, 1.0,
            null, null, null, null, 0.01);
        store.updateScores(id, lowScores);
        store.updateState(id, CandidateState.REJECTED);

        var scheduler = new DecayScheduler(store, 0.1, 1000);
        scheduler.runDecay("ns", "t1");

        assertThat(store.findCandidate(id).get().state()).isEqualTo(CandidateState.REJECTED);
    }

    @Test
    void decayArchivesPromotableBelowThreshold() {
        var components = List.of(new ComponentRef("a", 0), new ComponentRef("b", 1));
        String id = store.recordObservation("ns", "t1", components, CompositionMode.SEQUENTIAL, ObservationSource.SESSION_REPORTED);
        var lowScores = new CandidateScores(1, Instant.now(), 0.01, 0.5, 0.0,
            0.0, 0.0, null, null, 0.05);
        store.updateScores(id, lowScores);
        store.updateState(id, CandidateState.PROMOTABLE);

        var scheduler = new DecayScheduler(store, 0.5, 1000);
        scheduler.runDecay("ns", "t1");

        assertThat(store.findCandidate(id).get().state()).isEqualTo(CandidateState.ARCHIVED);
    }
}
