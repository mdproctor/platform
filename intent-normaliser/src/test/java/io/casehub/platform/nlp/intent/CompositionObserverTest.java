package io.casehub.platform.nlp.intent;

import io.casehub.platform.api.nlp.*;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Map;
import java.util.Set;
import static org.assertj.core.api.Assertions.*;

class CompositionObserverTest {

    private final InMemoryCompositionGraphStore store = new InMemoryCompositionGraphStore();

    @Test
    void reportSessionCreatesCandidate() {
        var observer = new CompositionObserver(store, () -> "tenant-1");
        var steps = List.of(
            new ResolvedStep(new AtomicIntent("check-balance", "banking", Set.of()),
                "check my balance", Map.of()),
            new ResolvedStep(new AtomicIntent("transfer", "banking", Set.of("amount")),
                "transfer fifty", Map.of("amount", "50")));

        observer.reportSession("banking", steps, CompositionMode.SEQUENTIAL);

        var candidates = store.findByNamespace("banking", "tenant-1", CandidateState.ACTIVE, 100);
        assertThat(candidates).hasSize(1);
        assertThat(candidates.get(0).components()).hasSize(2);
        assertThat(candidates.get(0).scores().compositeScore()).isGreaterThan(0.0);
    }

    @Test
    void singleStepSessionIsIgnored() {
        var observer = new CompositionObserver(store, () -> "tenant-1");
        var steps = List.of(
            new ResolvedStep(new AtomicIntent("check-balance", "banking", Set.of()),
                "check my balance", Map.of()));

        observer.reportSession("banking", steps, CompositionMode.SEQUENTIAL);

        var candidates = store.findByNamespace("banking", "tenant-1", CandidateState.ACTIVE, 100);
        assertThat(candidates).isEmpty();
    }

    @Test
    void emptySessionIsIgnored() {
        var observer = new CompositionObserver(store, () -> "tenant-1");
        observer.reportSession("banking", List.of(), CompositionMode.SEQUENTIAL);
        observer.reportSession("banking", null, CompositionMode.SEQUENTIAL);

        var candidates = store.findByNamespace("banking", "tenant-1", CandidateState.ACTIVE, 100);
        assertThat(candidates).isEmpty();
    }

    @Test
    void duplicateSessionIncrementsFrequency() {
        var observer = new CompositionObserver(store, () -> "tenant-1");
        var steps = List.of(
            new ResolvedStep(new AtomicIntent("check-balance", "banking", Set.of()),
                "check my balance", Map.of()),
            new ResolvedStep(new AtomicIntent("transfer", "banking", Set.of("amount")),
                "transfer fifty", Map.of("amount", "50")));

        observer.reportSession("banking", steps, CompositionMode.SEQUENTIAL);
        observer.reportSession("banking", steps, CompositionMode.SEQUENTIAL);

        var candidates = store.findByNamespace("banking", "tenant-1", CandidateState.ACTIVE, 100);
        assertThat(candidates).hasSize(1);
        assertThat(candidates.get(0).scores().frequency()).isEqualTo(2);
    }
}
