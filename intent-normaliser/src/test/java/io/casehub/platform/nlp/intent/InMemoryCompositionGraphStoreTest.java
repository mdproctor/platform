package io.casehub.platform.nlp.intent;

import io.casehub.platform.api.nlp.CompositionMode;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class InMemoryCompositionGraphStoreTest {

    private final InMemoryCompositionGraphStore store = new InMemoryCompositionGraphStore();

    @Test
    void recordObservationCreatesCandidate() {
        var components = List.of(
            new ComponentRef("check-balance", 0),
            new ComponentRef("transfer-funds", 1));

        String id = store.recordObservation("banking", "tenant-1", components, CompositionMode.SEQUENTIAL, ObservationSource.SESSION_REPORTED);

        assertThat(id).isNotBlank();
        var candidate = store.findCandidate(id);
        assertThat(candidate).isPresent();
        assertThat(candidate.get().namespace()).isEqualTo("banking");
        assertThat(candidate.get().tenancyId()).isEqualTo("tenant-1");
        assertThat(candidate.get().components()).hasSize(2);
        assertThat(candidate.get().scores().frequency()).isEqualTo(1);
        assertThat(candidate.get().state()).isEqualTo(CandidateState.ACTIVE);
    }

    @Test
    void duplicateObservationIncrementsFrequency() {
        var components = List.of(
            new ComponentRef("check-balance", 0),
            new ComponentRef("transfer-funds", 1));

        String id1 = store.recordObservation("banking", "tenant-1", components, CompositionMode.SEQUENTIAL, ObservationSource.SESSION_REPORTED);
        String id2 = store.recordObservation("banking", "tenant-1", components, CompositionMode.SEQUENTIAL, ObservationSource.SESSION_REPORTED);

        assertThat(id1).isEqualTo(id2);
        assertThat(store.findCandidate(id1).get().scores().frequency()).isEqualTo(2);
    }

    @Test
    void differentTenantsProduceSeparateCandidates() {
        var components = List.of(
            new ComponentRef("check-balance", 0),
            new ComponentRef("transfer-funds", 1));

        String id1 = store.recordObservation("banking", "tenant-1", components, CompositionMode.SEQUENTIAL, ObservationSource.SESSION_REPORTED);
        String id2 = store.recordObservation("banking", "tenant-2", components, CompositionMode.SEQUENTIAL, ObservationSource.SESSION_REPORTED);

        assertThat(id1).isNotEqualTo(id2);
    }

    @Test
    void findByComponentReturnsReverseIndex() {
        var compound1 = List.of(
            new ComponentRef("check-balance", 0),
            new ComponentRef("transfer-funds", 1));
        var compound2 = List.of(
            new ComponentRef("check-balance", 0),
            new ComponentRef("pay-bill", 1));

        store.recordObservation("banking", "tenant-1", compound1, CompositionMode.SEQUENTIAL, ObservationSource.SESSION_REPORTED);
        store.recordObservation("banking", "tenant-1", compound2, CompositionMode.SEQUENTIAL, ObservationSource.SESSION_REPORTED);

        var results = store.findByComponent("check-balance", "banking", "tenant-1");
        assertThat(results).hasSize(2);
    }

    @Test
    void findByNamespaceFiltersOnState() {
        var components = List.of(
            new ComponentRef("check-balance", 0),
            new ComponentRef("transfer-funds", 1));

        String id = store.recordObservation("banking", "tenant-1", components, CompositionMode.SEQUENTIAL, ObservationSource.SESSION_REPORTED);
        store.updateState(id, CandidateState.ARCHIVED);

        assertThat(store.findByNamespace("banking", "tenant-1", CandidateState.ACTIVE, 100)).isEmpty();
        assertThat(store.findByNamespace("banking", "tenant-1", CandidateState.ARCHIVED, 100)).hasSize(1);
    }

    @Test
    void statsReturnsComponentFrequency() {
        var compound1 = List.of(
            new ComponentRef("check-balance", 0),
            new ComponentRef("transfer-funds", 1));
        var compound2 = List.of(
            new ComponentRef("check-balance", 0),
            new ComponentRef("notify", 1));

        store.recordObservation("banking", "tenant-1", compound1, CompositionMode.SEQUENTIAL, ObservationSource.SESSION_REPORTED);
        store.recordObservation("banking", "tenant-1", compound2, CompositionMode.SEQUENTIAL, ObservationSource.SESSION_REPORTED);

        var stats = store.stats("banking", "tenant-1");
        assertThat(stats.totalCandidates()).isEqualTo(2);
        assertThat(stats.componentFrequency().get("check-balance")).isEqualTo(2);
        assertThat(stats.componentFrequency().get("transfer-funds")).isEqualTo(1);
    }

    @Test
    void differentModesProduceSeparateCandidates() {
        var components = List.of(
            new ComponentRef("check-balance", 0),
            new ComponentRef("check-credit", 1));

        String seq = store.recordObservation("banking", "t1", components, CompositionMode.SEQUENTIAL, ObservationSource.SESSION_REPORTED);
        String unord = store.recordObservation("banking", "t1", components, CompositionMode.UNORDERED, ObservationSource.SESSION_REPORTED);

        assertThat(seq).isNotEqualTo(unord);
    }

    @Test
    void unorderedModeProducesSameIdRegardlessOfComponentOrder() {
        var forward = List.of(
            new ComponentRef("check-balance", 0),
            new ComponentRef("check-credit", 1));
        var reversed = List.of(
            new ComponentRef("check-credit", 0),
            new ComponentRef("check-balance", 1));

        String id1 = store.recordObservation("banking", "t1", forward, CompositionMode.UNORDERED, ObservationSource.SESSION_REPORTED);
        String id2 = store.recordObservation("banking", "t1", reversed, CompositionMode.UNORDERED, ObservationSource.SESSION_REPORTED);

        assertThat(id1).isEqualTo(id2);
        assertThat(store.findCandidate(id1).get().scores().frequency()).isEqualTo(2);
    }

    @Test
    void updateScoresReplacesScores() {
        var components = List.of(
            new ComponentRef("a", 0),
            new ComponentRef("b", 1));
        String id = store.recordObservation("ns", "t1", components, CompositionMode.SEQUENTIAL, ObservationSource.SESSION_REPORTED);

        var newScores = new CandidateScores(10, java.time.Instant.now(), 8.0, 0.5, 0.9,
            0.85, 0.72, null, null, 0.75);
        store.updateScores(id, newScores);

        var candidate = store.findCandidate(id).orElseThrow();
        assertThat(candidate.scores().frequency()).isEqualTo(10);
        assertThat(candidate.scores().coherence()).isEqualTo(0.85);
        assertThat(candidate.scores().compositeScore()).isEqualTo(0.75);
    }

    @Test
    void recordCorpusObservationCreatesWithZeroFrequency() {
        var components = List.of(
                new ComponentRef("check-balance", 0),
                new ComponentRef("transfer-funds", 1));

        String id = store.recordCorpusObservation("banking", "tenant-1", components, CompositionMode.SEQUENTIAL, ObservationSource.CORPUS_ANALYSED);

        assertThat(id).isNotBlank();
        var candidate = store.findCandidate(id);
        assertThat(candidate).isPresent();
        assertThat(candidate.get().scores().frequency()).isEqualTo(0);
        assertThat(candidate.get().observationSources()).contains(ObservationSource.CORPUS_ANALYSED);
    }

    @Test
    void recordCorpusObservationDoesNotIncrementFrequency() {
        var components = List.of(
                new ComponentRef("check-balance", 0),
                new ComponentRef("transfer-funds", 1));

        String id1 = store.recordCorpusObservation("banking", "tenant-1", components, CompositionMode.SEQUENTIAL, ObservationSource.CORPUS_ANALYSED);
        String id2 = store.recordCorpusObservation("banking", "tenant-1", components, CompositionMode.SEQUENTIAL, ObservationSource.CORPUS_ANALYSED);

        assertThat(id1).isEqualTo(id2);
        assertThat(store.findCandidate(id1).get().scores().frequency()).isEqualTo(0);
    }

    @Test
    void recordCorpusObservationPreservesSessionFrequency() {
        var components = List.of(
                new ComponentRef("check-balance", 0),
                new ComponentRef("transfer-funds", 1));

        store.recordObservation("banking", "tenant-1", components, CompositionMode.SEQUENTIAL, ObservationSource.SESSION_REPORTED);
        store.recordObservation("banking", "tenant-1", components, CompositionMode.SEQUENTIAL, ObservationSource.SESSION_REPORTED);

        store.recordCorpusObservation("banking", "tenant-1", components, CompositionMode.SEQUENTIAL, ObservationSource.CORPUS_ANALYSED);

        var candidate = store.findCandidate(
                store.recordCorpusObservation("banking", "tenant-1", components, CompositionMode.SEQUENTIAL, ObservationSource.CORPUS_ANALYSED));
        assertThat(candidate.get().scores().frequency()).isEqualTo(2);
        assertThat(candidate.get().observationSources()).containsExactlyInAnyOrder(
                ObservationSource.SESSION_REPORTED, ObservationSource.CORPUS_ANALYSED);
    }

}
