package io.casehub.platform.nlp.intent;

import io.casehub.platform.api.nlp.CompositionMode;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.List;
import static org.assertj.core.api.Assertions.*;

class EvaluationTriggerTest {

    private final InMemoryCompositionGraphStore store = new InMemoryCompositionGraphStore();

    @Test
    void candidateBelowThresholdIsNotTriggered() {
        var components = List.of(new ComponentRef("a", 0), new ComponentRef("b", 1));
        String id = store.recordObservation("ns", "t1", components, CompositionMode.SEQUENTIAL, ObservationSource.SESSION_REPORTED);

        var trigger = new EvaluationTrigger(store, 0.9);
        boolean triggered = trigger.checkThreshold(id);

        assertThat(triggered).isFalse();
        assertThat(store.findCandidate(id).get().state()).isEqualTo(CandidateState.ACTIVE);
    }

    @Test
    void candidateAboveThresholdIsTriggered() {
        var components = List.of(new ComponentRef("a", 0), new ComponentRef("b", 1));
        String id = store.recordObservation("ns", "t1", components, CompositionMode.SEQUENTIAL, ObservationSource.SESSION_REPORTED);
        var highScores = new CandidateScores(50, Instant.now(), 50.0, 0.5, 1.0,
            null, null, null, null, 0.8);
        store.updateScores(id, highScores);

        var trigger = new EvaluationTrigger(store, 0.5);
        boolean triggered = trigger.checkThreshold(id);

        assertThat(triggered).isTrue();
        assertThat(store.findCandidate(id).get().state()).isEqualTo(CandidateState.EVALUATING);
    }

    @Test
    void alreadyEvaluatedCandidateIsNotTriggeredAgain() {
        var components = List.of(new ComponentRef("a", 0), new ComponentRef("b", 1));
        String id = store.recordObservation("ns", "t1", components, CompositionMode.SEQUENTIAL, ObservationSource.SESSION_REPORTED);
        var scoredWithLlm = new CandidateScores(50, Instant.now(), 50.0, 0.5, 1.0,
            0.85, 0.72, null, null, 0.8);
        store.updateScores(id, scoredWithLlm);

        var trigger = new EvaluationTrigger(store, 0.5);
        boolean triggered = trigger.checkThreshold(id);

        assertThat(triggered).isFalse();
    }

    @Test
    void nonActiveCandidateIsNotTriggered() {
        var components = List.of(new ComponentRef("a", 0), new ComponentRef("b", 1));
        String id = store.recordObservation("ns", "t1", components, CompositionMode.SEQUENTIAL, ObservationSource.SESSION_REPORTED);
        var highScores = new CandidateScores(50, Instant.now(), 50.0, 0.5, 1.0,
            null, null, null, null, 0.8);
        store.updateScores(id, highScores);
        store.updateState(id, CandidateState.ARCHIVED);

        var trigger = new EvaluationTrigger(store, 0.5);
        boolean triggered = trigger.checkThreshold(id);

        assertThat(triggered).isFalse();
    }
}
