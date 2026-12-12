package io.casehub.platform.nlp.intent;

import io.casehub.platform.api.mcp.ComponentStatus;
import io.casehub.platform.api.mcp.DomainReport;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class IntentNormaliserReportProviderTest {

    @Test
    void reportSurfacesPerNamespaceMetrics() {
        var metrics = new IntentMetrics();
        metrics.recordPromotion("banking");
        metrics.recordPromotion("banking");
        metrics.recordRejection("banking");
        metrics.recordMechanicalResolve("retail");

        var provider = new IntentNormaliserReportProvider(metrics);
        DomainReport report = provider.report("intent-normaliser");

        assertThat(report.domain()).isEqualTo("intent-normaliser");
        assertThat(report.status()).isEqualTo(ComponentStatus.AVAILABLE);

        @SuppressWarnings("unchecked")
        Map<String, Object> banking = (Map<String, Object>) report.metadata().get("banking");
        assertThat(banking).containsEntry("promotions", 2L);
        assertThat(banking).containsEntry("rejections", 1L);

        @SuppressWarnings("unchecked")
        Map<String, Object> retail = (Map<String, Object>) report.metadata().get("retail");
        assertThat(retail).containsEntry("mechanicalResolves", 1L);
    }

    @Test
    void emptyMetricsProducesEmptyReport() {
        var provider = new IntentNormaliserReportProvider(new IntentMetrics());
        DomainReport report = provider.report("intent-normaliser");

        assertThat(report.metadata()).isEmpty();
        assertThat(report.status()).isEqualTo(ComponentStatus.AVAILABLE);
    }
}
