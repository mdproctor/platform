package io.casehub.platform.nlp.intent;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class IntentMetricsTest {

    @Test
    void recordsAndSnapshotsFourOutcomeCounters() {
        var metrics = new IntentMetrics();

        metrics.recordCorpusHit("banking");
        metrics.recordCorpusHit("banking");
        metrics.recordStructuralHit("banking");
        metrics.recordAmbiguous("banking");
        metrics.recordUnresolved("banking");
        metrics.recordPromotion("banking");
        metrics.recordRejection("banking");

        Map<String, Object> snapshot = metrics.snapshot("banking");
        assertThat(snapshot).containsEntry("corpusHits", 2L);
        assertThat(snapshot).containsEntry("structuralHits", 1L);
        assertThat(snapshot).containsEntry("ambiguous", 1L);
        assertThat(snapshot).containsEntry("unresolved", 1L);
        assertThat(snapshot).containsEntry("promotions", 1L);
        assertThat(snapshot).containsEntry("rejections", 1L);
    }

    @Test
    void snapshotIncludesDerivedMetrics() {
        var metrics = new IntentMetrics();

        for (int i = 0; i < 7; i++) {metrics.recordCorpusHit("ns");}
        metrics.recordStructuralHit("ns");
        metrics.recordStructuralHit("ns");
        metrics.recordAmbiguous("ns");
        metrics.recordUnresolved("ns");
        metrics.recordUnresolved("ns");

        Map<String, Object> snapshot = metrics.snapshot("ns");
        assertThat((double) snapshot.get("missRate")).isCloseTo(2.0 / 12, org.assertj.core.data.Offset.offset(0.0001));
        assertThat((double) snapshot.get("ambiguousRate")).isCloseTo(1.0 / 12, org.assertj.core.data.Offset.offset(0.0001));
        assertThat((double) snapshot.get("corpusCoverage")).isCloseTo(7.0 / 9, org.assertj.core.data.Offset.offset(0.0001));
    }

    @Test
    void derivedMetricsReturnZeroWhenNoQueries() {
        var metrics = new IntentMetrics();
        metrics.recordPromotion("empty");

        Map<String, Object> snapshot = metrics.snapshot("empty");
        assertThat((double) snapshot.get("missRate")).isEqualTo(0.0);
        assertThat((double) snapshot.get("ambiguousRate")).isEqualTo(0.0);
        assertThat((double) snapshot.get("corpusCoverage")).isEqualTo(0.0);
    }

    @Test
    void namespacesAreIsolated() {
        var metrics = new IntentMetrics();

        metrics.recordCorpusHit("banking");
        metrics.recordCorpusHit("retail");
        metrics.recordCorpusHit("retail");

        assertThat(metrics.snapshot("banking")).containsEntry("corpusHits", 1L);
        assertThat(metrics.snapshot("retail")).containsEntry("corpusHits", 2L);
    }

    @Test
    void unknownNamespaceReturnsEmptySnapshot() {
        var metrics = new IntentMetrics();
        assertThat(metrics.snapshot("unknown")).isEmpty();
    }

    @Test
    void namespacesTracksRecordedNamespaces() {
        var metrics = new IntentMetrics();

        metrics.recordCorpusHit("banking");
        metrics.recordUnresolved("retail");

        assertThat(metrics.namespaces()).containsExactlyInAnyOrder("banking", "retail");
    }
}
