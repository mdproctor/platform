package io.casehub.platform.nlp.intent;

import io.casehub.template.registry.MatchTrace;
import io.casehub.template.registry.MatchTraceResult;
import io.casehub.template.registry.TemplateMatch;
import io.casehub.template.registry.TemplateNamespace;
import io.casehub.template.registry.TemplateSchema;
import io.casehub.template.registry.UnifiedTemplateRegistry;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

final class StubTemplateRegistry implements UnifiedTemplateRegistry {

    private MatchTraceResult nextTraceResult;
    private TemplateMatch nextStructuralResult;
    private final Map<String, List<TemplateSchema>> schemasByNamespace = new LinkedHashMap<>();

    void willReturn(final TemplateMatch result, final MatchTrace trace) {
        this.nextTraceResult = new MatchTraceResult(result, trace);
    }

    void willMatchStructurally(final TemplateMatch result) {
        this.nextStructuralResult = result;
    }

    void addSchema(final TemplateSchema schema) {
        schemasByNamespace.computeIfAbsent(schema.namespace(), k -> new ArrayList<>()).add(schema);
    }

    @Override
    public MatchTraceResult matchWithTrace(final String namespaceName, final String input) {
        if (nextTraceResult == null) throw new IllegalStateException("No result configured");
        return nextTraceResult;
    }

    @Override
    public List<TemplateSchema> schemas(final String namespaceName) {
        return schemasByNamespace.getOrDefault(namespaceName, List.of());
    }

    @Override
    public Set<String> namespaces() {
        return new LinkedHashSet<>(schemasByNamespace.keySet());
    }

    @Override public void register(final TemplateNamespace namespace) {}
    @Override public void deregister(final String namespaceName) {}
    @Override
    public TemplateMatch match(final String input) {
        if (nextStructuralResult != null) return nextStructuralResult;
        throw new UnsupportedOperationException();
    }
    @Override public TemplateMatch match(final String namespaceName, final String input) { throw new UnsupportedOperationException(); }
    @Override public MatchTraceResult matchWithTrace(final String input) { throw new UnsupportedOperationException(); }
    @Override public String generate(final String namespaceName, final String templateName, final Map<String, String> values) { throw new UnsupportedOperationException(); }
    @Override public Optional<TemplateSchema> schema(final String namespaceName, final String templateName) {
        return schemasByNamespace.getOrDefault(namespaceName, List.of()).stream()
                .filter(s -> s.templateName().equals(templateName))
                .findFirst();
    }
}
