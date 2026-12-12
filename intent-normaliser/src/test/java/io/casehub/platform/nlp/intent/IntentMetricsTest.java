package io.casehub.platform.nlp.intent;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class IntentMetricsTest {

    @Test
    void recordsAndSnapshotsCounters() {
        var metrics = new IntentMetrics();

        metrics.recordPromotion("banking");
        metrics.recordPromotion("banking");
        metrics.recordRejection("banking");
        metrics.recordMechanicalResolve("banking");
        metrics.recordMechanicalResolve("banking");
        metrics.recordMechanicalResolve("banking");
        metrics.recordLlmFallthrough("banking");

        Map<String, Object> snapshot = metrics.snapshot("banking");
        assertThat(snapshot).containsEntry("promotions", 2L);
        assertThat(snapshot).containsEntry("rejections", 1L);
        assertThat(snapshot).containsEntry("mechanicalResolves", 3L);
        assertThat(snapshot).containsEntry("llmFallthroughs", 1L);
    }

    @Test
    void namespacesAreIsolated() {
        var metrics = new IntentMetrics();

        metrics.recordPromotion("banking");
        metrics.recordPromotion("retail");
        metrics.recordPromotion("retail");

        assertThat(metrics.snapshot("banking")).containsEntry("promotions", 1L);
        assertThat(metrics.snapshot("retail")).containsEntry("promotions", 2L);
    }

    @Test
    void unknownNamespaceReturnsEmptySnapshot() {
        var metrics = new IntentMetrics();
        assertThat(metrics.snapshot("unknown")).isEmpty();
    }

    @Test
    void namespacesTracksRecordedNamespaces() {
        var metrics = new IntentMetrics();

        metrics.recordPromotion("banking");
        metrics.recordRejection("retail");

        assertThat(metrics.namespaces()).containsExactlyInAnyOrder("banking", "retail");
    }
}
