package io.casehub.template.registry.llm;

import io.casehub.platform.api.nlp.ManagedVariationCorpus;
import io.casehub.platform.api.nlp.VariationCorpusRegistry;
import io.casehub.template.registry.CollisionDetector;
import io.casehub.template.registry.IntentStructure;
import io.casehub.template.registry.NamespaceMatchConfig;
import io.casehub.template.registry.TemplateSchema;
import io.casehub.template.registry.UnifiedTemplateRegistry;
import io.casehub.template.registry.VariationConfirmedEvent;
import io.casehub.template.registry.VariationRejectedEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.ObservesAsync;
import jakarta.inject.Inject;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;

@ApplicationScoped
public class CrossNamespaceTransferObserver {

    private static final Logger LOG = Logger.getLogger(CrossNamespaceTransferObserver.class.getName());

    private final UnifiedTemplateRegistry registry;
    private final VariationCorpusRegistry corpusRegistry;

    @Inject
    public CrossNamespaceTransferObserver(UnifiedTemplateRegistry registry,
                                          VariationCorpusRegistry corpusRegistry) {
        this.registry = Objects.requireNonNull(registry, "registry");
        this.corpusRegistry = Objects.requireNonNull(corpusRegistry, "corpusRegistry");
    }

    private ManagedVariationCorpus createVolatileCorpus() {
        return new VolatileCorpus();
    }

    public void onVariationConfirmed(@ObservesAsync VariationConfirmedEvent event) {
        try {
            processTransfer(event);
        } catch (Exception e) {
            LOG.log(Level.WARNING, "Cross-namespace transfer failed for "
                    + event.namespace() + ":" + event.templateName(), e);
        }
    }

    public void onVariationRejected(@ObservesAsync VariationRejectedEvent event) {
        try {
            processRejection(event);
        } catch (Exception e) {
            LOG.log(Level.WARNING, "Cross-namespace rejection handling failed for "
                    + event.namespace() + ":" + event.templateName(), e);
        }
    }

    private void processTransfer(VariationConfirmedEvent event) {
        Optional<TemplateSchema> sourceSchemaOpt = registry.schema(event.namespace(), event.templateName());
        if (sourceSchemaOpt.isEmpty()) return;

        TemplateSchema sourceSchema = sourceSchemaOpt.get();
        if (event.patternIndex() < 0 || event.patternIndex() >= sourceSchema.structuralSummaries().size()) return;

        TemplateSchema.StructuralSummary sourceSummary = sourceSchema.structuralSummaries().get(event.patternIndex());
        IntentStructure sourceStructure = IntentStructure.of(sourceSummary);

        String reconstructed = reconstructPattern(event.originalText(), event.extractedFields());
        if (reconstructed == null) return;

        if (!validateReconstruction(reconstructed, sourceSchema, event.patternIndex())) return;

        List<String> sourceVarNames = extractVariableNames(sourceSummary);

        for (String targetNs : registry.namespaces()) {
            if (targetNs.equals(event.namespace())) continue;

            Optional<NamespaceMatchConfig> configOpt = registry.namespaceConfig(targetNs);
            if (configOpt.isPresent() && configOpt.get().governance()) continue;

            for (TemplateSchema targetSchema : registry.schemas(targetNs)) {
                transferToTarget(sourceStructure, sourceVarNames, reconstructed,
                        targetNs, targetSchema, event);
            }
        }
    }

    private void transferToTarget(IntentStructure sourceStructure,
                                   List<String> sourceVarNames,
                                   String reconstructed,
                                   String targetNs,
                                   TemplateSchema targetSchema,
                                   VariationConfirmedEvent event) {
        for (int i = 0; i < targetSchema.structuralSummaries().size(); i++) {
            TemplateSchema.StructuralSummary targetSummary = targetSchema.structuralSummaries().get(i);
            IntentStructure targetStructure = IntentStructure.of(targetSummary);

            if (!sourceStructure.matches(targetStructure)) continue;

            List<String> targetVarNames = extractVariableNames(targetSummary);
            String remapped = remapVariables(reconstructed, sourceVarNames, targetVarNames);
            if (remapped == null) continue;

            ManagedVariationCorpus rejections = corpusRegistry.resolveOrCreate(
                    targetNs + ":rejections", this::createVolatileCorpus);
            if (rejections.lookup(remapped).isPresent() ||
                rejections.variationsOf(targetSchema.templateName()).contains(remapped)) {
                continue;
            }

            List<CollisionDetector.Collision> collisions = CollisionDetector.detect(
                    List.of(remapped), targetSchema.variables(),
                    targetNs, targetSchema.templateName(), registry);
            if (!collisions.isEmpty()) continue;

            if (!(registry instanceof AdaptiveTemplateRegistry adaptive)) continue;
            adaptive.registerLearnedVariationAndPersist(targetNs, targetSchema.templateName(), remapped);

            ManagedVariationCorpus transferred = corpusRegistry.resolveOrCreate(
                    targetNs + ":transferred", this::createVolatileCorpus);
            transferred.register(targetSchema.templateName(), Set.of(remapped));

            LOG.fine("Transferred pattern '" + remapped + "' to "
                    + targetNs + ":" + targetSchema.templateName()
                    + " from " + event.namespace() + ":" + event.templateName());
            break;
        }
    }

    private void processRejection(VariationRejectedEvent event) {
        Optional<TemplateSchema> schemaOpt = registry.schema(event.namespace(), event.templateName());
        if (schemaOpt.isEmpty()) return;

        TemplateSchema schema = schemaOpt.get();
        if (event.patternIndex() < 0 || event.patternIndex() >= schema.patterns().size()) return;

        String pattern = schema.patterns().get(event.patternIndex());

        ManagedVariationCorpus rejections = corpusRegistry.resolveOrCreate(
                event.namespace() + ":rejections", this::createVolatileCorpus);
        rejections.register(event.templateName(), Set.of(pattern));

        ManagedVariationCorpus transferred = corpusRegistry.resolveOrCreate(
                event.namespace() + ":transferred", this::createVolatileCorpus);
        transferred.remove(event.templateName(), pattern);
    }

    static String reconstructPattern(String originalText, Map<String, String> extractedFields) {
        if (extractedFields == null || extractedFields.isEmpty()) return null;

        List<Map.Entry<String, String>> sorted = new ArrayList<>(extractedFields.entrySet());
        sorted.sort(Comparator.comparingInt((Map.Entry<String, String> e) -> e.getValue().length()).reversed());

        String result = originalText;
        for (var entry : sorted) {
            String value = entry.getValue();
            String varName = entry.getKey();
            int idx = result.indexOf(value);
            if (idx < 0) return null;
            result = result.substring(0, idx) + "${" + varName + "}" + result.substring(idx + value.length());
        }
        return result;
    }

    private boolean validateReconstruction(String reconstructed, TemplateSchema schema, int patternIndex) {
        if (patternIndex >= schema.patterns().size()) return false;
        String originalPattern = schema.patterns().get(patternIndex);
        for (String varName : schema.variables().keySet()) {
            String placeholder = "${" + varName + "}";
            if (originalPattern.contains(placeholder) && !reconstructed.contains(placeholder)) {
                return false;
            }
        }
        return true;
    }

    static String remapVariables(String pattern, List<String> sourceVars, List<String> targetVars) {
        if (sourceVars.size() != targetVars.size()) return null;
        String result = pattern;
        for (int i = 0; i < sourceVars.size(); i++) {
            String sourceVar = sourceVars.get(i);
            String targetVar = targetVars.get(i);
            if (!sourceVar.equals(targetVar)) {
                result = result.replace("${" + sourceVar + "}", "${" + targetVar + "}");
            }
        }
        return result;
    }

    private static List<String> extractVariableNames(TemplateSchema.StructuralSummary summary) {
        List<String> vars = new ArrayList<>();
        for (var e : summary.elements()) {
            if (("CLAUSE".equals(e.kind()) || "VARIABLE".equals(e.kind())) && e.variableName() != null) {
                vars.add(e.variableName());
            }
        }
        return vars;
    }

    private static final class VolatileCorpus implements ManagedVariationCorpus {
        private final java.util.concurrent.ConcurrentHashMap<String, Set<String>> data = new java.util.concurrent.ConcurrentHashMap<>();
        private final java.util.concurrent.ConcurrentHashMap<String, String> index = new java.util.concurrent.ConcurrentHashMap<>();
        private volatile java.time.Instant lastUpdated;

        @Override public Optional<String> lookup(String surfaceForm) {
            String c = index.get(surfaceForm);
            if (c != null) return Optional.of(c);
            if (data.containsKey(surfaceForm)) return Optional.of(surfaceForm);
            return Optional.empty();
        }
        @Override public void register(String canonical, Set<String> variations) {
            data.merge(canonical, new java.util.HashSet<>(variations), (a, b) -> { a.addAll(b); return a; });
            index.put(canonical, canonical);
            for (String v : variations) index.put(v, canonical);
            lastUpdated = java.time.Instant.now();
        }
        @Override public Set<String> variationsOf(String canonical) {
            Set<String> v = data.get(canonical);
            return v != null ? Set.copyOf(v) : Set.of();
        }
        @Override public int size() { return data.size(); }
        @Override public boolean remove(String canonical, String surfaceForm) {
            Set<String> v = data.get(canonical);
            if (v == null) return false;
            boolean removed = v.remove(surfaceForm);
            if (removed) { index.remove(surfaceForm); lastUpdated = java.time.Instant.now(); }
            return removed;
        }
        @Override public boolean removeCanonical(String canonical) {
            Set<String> v = data.remove(canonical);
            if (v == null) return false;
            index.remove(canonical);
            v.forEach(index::remove);
            lastUpdated = java.time.Instant.now();
            return true;
        }
        @Override public Set<String> allCanonicals() { return Set.copyOf(data.keySet()); }
        @Override public Set<String> search(String query) {
            String lq = query.toLowerCase();
            Set<String> r = new java.util.HashSet<>();
            data.keySet().stream().filter(k -> k.toLowerCase().contains(lq)).forEach(r::add);
            index.keySet().stream().filter(k -> k.toLowerCase().contains(lq)).forEach(r::add);
            return r;
        }
        @Override public java.time.Instant lastUpdated() { return lastUpdated; }
    }
}
