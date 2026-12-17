package io.casehub.platform.nlp.intent;

import io.casehub.platform.api.nlp.CompositionMode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.assertj.core.api.Assertions.*;

class CascadeCollapserTest {

    private InMemoryCompositionGraphStore store;
    private CascadeCollapser collapser;

    @BeforeEach
    void setUp() {
        store = new InMemoryCompositionGraphStore();
        collapser = new CascadeCollapser(store, 3);
    }

    @Test
    void collapsesParentContainingPromotedSubSequence() {
        // Parent: [A, B, C] — promoted: [A, B] → new parent: [AB, C]
        store.recordObservation("ns", "t1",
            List.of(new ComponentRef("A", 0), new ComponentRef("B", 1), new ComponentRef("C", 2)),
            CompositionMode.SEQUENTIAL, ObservationSource.SESSION_REPORTED);

        var effects = collapser.collapse("AB", "ns", "t1",
            List.of(new ComponentRef("A", 0), new ComponentRef("B", 1)));

        assertThat(effects).hasSize(1);
        assertThat(effects.get(0).archived()).isTrue();
        assertThat(effects.get(0).collapsedComponents())
            .extracting(ComponentRef::intentName)
            .containsExactly("AB", "C");
    }

    @Test
    void leavesUnrelatedCandidatesAlone() {
        store.recordObservation("ns", "t1",
            List.of(new ComponentRef("X", 0), new ComponentRef("Y", 1)),
            CompositionMode.SEQUENTIAL, ObservationSource.SESSION_REPORTED);

        var effects = collapser.collapse("AB", "ns", "t1",
            List.of(new ComponentRef("A", 0), new ComponentRef("B", 1)));

        assertThat(effects).isEmpty();
    }

    @Test
    void collapsesUnorderedSubset() {
        store.recordObservation("ns", "t1",
            List.of(new ComponentRef("A", 0), new ComponentRef("C", 1), new ComponentRef("B", 2)),
            CompositionMode.UNORDERED, ObservationSource.SESSION_REPORTED);

        var effects = collapser.collapse("AB", "ns", "t1",
            List.of(new ComponentRef("A", 0), new ComponentRef("B", 1)));

        assertThat(effects).hasSize(1);
        assertThat(effects.get(0).collapsedComponents())
            .extracting(ComponentRef::intentName)
            .containsExactly("AB", "C");
    }

    @Test
    void emptyGraphReturnsNoEffects() {
        var effects = collapser.collapse("AB", "ns", "t1",
            List.of(new ComponentRef("A", 0), new ComponentRef("B", 1)));
        assertThat(effects).isEmpty();
    }
}
