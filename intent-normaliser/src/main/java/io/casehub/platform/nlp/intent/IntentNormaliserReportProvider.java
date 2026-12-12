package io.casehub.platform.nlp.intent;

import io.casehub.platform.api.mcp.ComponentStatus;
import io.casehub.platform.api.mcp.DomainReport;
import io.casehub.platform.api.mcp.DomainReportProvider;
import io.casehub.platform.api.mcp.McpDomain;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import java.util.LinkedHashMap;
import java.util.Map;

@McpDomain("intent-normaliser")
@ApplicationScoped
public class IntentNormaliserReportProvider implements DomainReportProvider {

    private final IntentMetrics metrics;

    @Inject
    public IntentNormaliserReportProvider(IntentMetrics metrics) {
        this.metrics = metrics;
    }

    @Override
    public DomainReport report(String domain) {
        Map<String, Object> metadata = new LinkedHashMap<>();
        for (String namespace : metrics.namespaces()) {
            metadata.put(namespace, metrics.snapshot(namespace));
        }
        return new DomainReport(domain, ComponentStatus.AVAILABLE, Map.of(), metadata);
    }
}
