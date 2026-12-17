package io.casehub.platform.nlp.intent;

import io.casehub.platform.api.nlp.AtomicIntent;
import io.casehub.platform.api.nlp.CompositionMode;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Set;
import static org.assertj.core.api.Assertions.*;

class MechanicalScorerTest {

    private final InMemoryCompositionGraphStore store = new InMemoryCompositionGraphStore();

    @Test
    void updateScoresComputesCompositeFromMechanicalDimensions() {
        var components = List.of(
            new ComponentRef("check-balance", 0),
            new ComponentRef("transfer-funds", 1));
        String id = store.recordObservation("banking", "t1", components, CompositionMode.SEQUENTIAL, ObservationSource.SESSION_REPORTED);

        var intents = List.of(
            new AtomicIntent("check-balance", "banking", Set.of()),
            new AtomicIntent("transfer-funds", "banking", Set.of("amount")));

        var scorer = new MechanicalScorer(store);
        scorer.updateScores(id, intents);

        var candidate = store.findCandidate(id).orElseThrow();
        assertThat(candidate.scores().compositeScore()).isGreaterThan(0.0);
        assertThat(candidate.scores().complexity()).isEqualTo(0.5);
        assertThat(candidate.scores().parameterCompatibility()).isEqualTo(1.0);
    }

    @Test
    void overlappingParametersReduceCompatibility() {
        var intents = List.of(
            new AtomicIntent("intent-a", "ns", Set.of("amount", "currency")),
            new AtomicIntent("intent-b", "ns", Set.of("amount", "target")));

        double compat = MechanicalScorer.computeParameterCompatibility(intents);
        assertThat(compat).isLessThan(1.0);
    }

    @Test
    void disjointParametersGiveFullCompatibility() {
        var intents = List.of(
            new AtomicIntent("intent-a", "ns", Set.of("accountId")),
            new AtomicIntent("intent-b", "ns", Set.of("recipientId")));

        double compat = MechanicalScorer.computeParameterCompatibility(intents);
        assertThat(compat).isEqualTo(1.0);
    }

    @Test
    void emptyParametersGiveFullCompatibility() {
        var intents = List.of(
            new AtomicIntent("intent-a", "ns", Set.of()),
            new AtomicIntent("intent-b", "ns", Set.of()));

        double compat = MechanicalScorer.computeParameterCompatibility(intents);
        assertThat(compat).isEqualTo(1.0);
    }
}
