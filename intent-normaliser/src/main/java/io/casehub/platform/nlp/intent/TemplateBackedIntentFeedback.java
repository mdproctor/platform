package io.casehub.platform.nlp.intent;

import io.casehub.platform.api.nlp.IntentFeedback;
import io.casehub.platform.api.nlp.IntentResolution;
import io.casehub.platform.api.nlp.IntentSessionReporter;
import io.casehub.platform.api.nlp.ResolvedStep;
import io.casehub.platform.api.nlp.VariationCorpusRegistry;
import io.casehub.template.registry.CollisionDetector;
import io.casehub.template.registry.UnifiedTemplateRegistry;
import io.casehub.template.registry.VariationConfirmedEvent;
import io.casehub.template.registry.VariationLiteralRegisteredEvent;
import io.casehub.template.registry.VariationRejectedEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.inject.Inject;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;

@ApplicationScoped
public class TemplateBackedIntentFeedback implements IntentFeedback {

    private static final Logger LOG = Logger.getLogger(TemplateBackedIntentFeedback.class.getName());
    private static final java.util.Set<String> UNCONSTRAINED_TYPES = java.util.Set.of(
            "TEXT", "ANY", "NAME", "STATE", "THING", "PROPERTY", "VALUE");


    private final VariationCorpusRegistry                                              corpusRegistry;
    private final UnifiedTemplateRegistry                                              templateRegistry;
    private final IntentMetrics                                                        metrics;
    private final Event<VariationConfirmedEvent>                                       confirmedEvent;
    private final Event<VariationRejectedEvent>                                        rejectedEvent;
    private final Event<io.casehub.template.registry.VariationTemplateRegisteredEvent> templateRegisteredEvent;
    private final Event<VariationLiteralRegisteredEvent>                               variationRegisteredEvent;
    private final IntentSessionReporter                                                sessionReporter;
    private final io.casehub.platform.api.nlp.PendingVariationHandler                  pendingHandler;


    @Inject
    public TemplateBackedIntentFeedback(final VariationCorpusRegistry corpusRegistry,
                                        final UnifiedTemplateRegistry templateRegistry,
                                        final IntentMetrics metrics,
                                        final Event<VariationConfirmedEvent> confirmedEvent,
                                        final Event<VariationRejectedEvent> rejectedEvent,
                                        final Event<io.casehub.template.registry.VariationTemplateRegisteredEvent> templateRegisteredEvent,
                                        final Event<VariationLiteralRegisteredEvent> variationRegisteredEvent,
                                        final IntentSessionReporter sessionReporter,
                                        final io.casehub.platform.api.nlp.PendingVariationHandler pendingHandler) {
        this.corpusRegistry           = Objects.requireNonNull(corpusRegistry, "corpusRegistry");
        this.templateRegistry         = Objects.requireNonNull(templateRegistry, "templateRegistry");
        this.metrics                  = Objects.requireNonNull(metrics, "metrics");
        this.confirmedEvent           = Objects.requireNonNull(confirmedEvent, "confirmedEvent");
        this.rejectedEvent            = Objects.requireNonNull(rejectedEvent, "rejectedEvent");
        this.templateRegisteredEvent  = Objects.requireNonNull(templateRegisteredEvent, "templateRegisteredEvent");
        this.variationRegisteredEvent = Objects.requireNonNull(variationRegisteredEvent, "variationRegisteredEvent");
        this.sessionReporter          = Objects.requireNonNull(sessionReporter, "sessionReporter");
        this.pendingHandler           = Objects.requireNonNull(pendingHandler, "pendingHandler");
    }

    @Override
    public void confirm(final IntentResolution.Resolved resolved, final String originalText) {
        Objects.requireNonNull(resolved, "resolved");
        Objects.requireNonNull(originalText, "originalText");

        String namespace  = resolved.intent().namespace();
        String intentName = resolved.intent().name();

        List<CollisionDetector.Collision> collisions = CollisionDetector.detect(
                List.of(originalText), Map.of(), namespace, intentName, templateRegistry);

        if (!collisions.isEmpty()) {
            CollisionDetector.Collision first = collisions.get(0);
            LOG.warning("Collision detected — variation '" + originalText
                        + "' for intent '" + intentName + "' matches '"
                        + first.collidingTemplate() + "' in namespace '"
                        + first.collidingNamespace() + "' — registration rejected");
            metrics.recordRejection(namespace);
            return;
        }

        boolean approvalRequired = templateRegistry.namespaceConfig(namespace)
                .map(io.casehub.template.registry.NamespaceMatchConfig::approvalRequired).orElse(false);

        if (approvalRequired) {
            pendingHandler.submit(new io.casehub.platform.api.nlp.PendingVariation(
                    namespace, intentName, originalText,
                    io.casehub.platform.api.nlp.VariationSource.CONFIRMED, null, java.time.Instant.now()));
            metrics.recordPromotion(namespace);
        } else {
            corpusRegistry.resolve(namespace)
                          .ifPresentOrElse(
                                  corpus -> {
                                      corpus.register(intentName, Set.of(originalText),
                                              io.casehub.platform.api.nlp.VariationSource.CONFIRMED, null);
                                      metrics.recordPromotion(namespace);
                                      variationRegisteredEvent.fireAsync(new VariationLiteralRegisteredEvent(
                                              namespace, intentName, originalText));
                                  },
                                  () -> LOG.warning("No variation corpus for namespace '"
                                                    + namespace + "' — skipping confirmation of '" + intentName + "'"));
        }

        if (resolved.patternIndex() >= 0) {
            confirmedEvent.fireAsync(new VariationConfirmedEvent(
                    namespace, intentName, resolved.patternIndex(),
                    originalText, resolved.extractedFields()));

            corpusRegistry.resolve(namespace + ":transferred").ifPresent(transferred ->
                                                                                 templateRegistry.schema(namespace, intentName).ifPresent(schema -> {
                                                                                     if (resolved.patternIndex() < schema.patterns().size()) {
                                                                                         String pattern = schema.patterns().get(resolved.patternIndex());
                                                                                         transferred.remove(intentName, pattern);
                                                                                     }
                                                                                 }));
        }

        attemptTemplateRegistration(resolved, originalText, namespace, intentName);
    }

    private void attemptTemplateRegistration(IntentResolution.Resolved resolved, String originalText,
                                             String namespace, String intentName) {
        if (resolved.extractedFields().isEmpty()) {return;}

        Map<String, String> fieldTypes = resolveFieldTypes(namespace, intentName, resolved.extractedFields());
        if (fieldTypes == null) {return;}

        String templatePattern = deriveTemplate(originalText, resolved.extractedFields());
        int    fixedWordCount  = countFixedWords(templatePattern, resolved.extractedFields().keySet());
        if (fixedWordCount < 2) {return;}

        if (hasAdjacentUnconstrainedSlots(templatePattern, fieldTypes)) {return;}

        corpusRegistry.resolve(namespace).ifPresent(corpus -> {
            if (hasTemplateCollision(namespace, intentName, templatePattern, corpus)) {return;}
            corpus.registerTemplate(intentName, templatePattern, fieldTypes);
            metrics.recordTemplateRegistration(namespace);
            templateRegisteredEvent.fireAsync(new io.casehub.template.registry.VariationTemplateRegisteredEvent(
                    namespace, intentName, templatePattern, fieldTypes));
        });
    }

    private String deriveTemplate(String originalText, Map<String, String> fields) {
        java.util.List<Map.Entry<String, String>> sorted = fields.entrySet().stream()
                                                                 .sorted((a, b) -> Integer.compare(b.getValue().length(), a.getValue().length()))
                                                                 .toList();
        String result = originalText;
        for (var entry : sorted) {
            result = result.replace(entry.getValue(), "{" + entry.getKey() + "}");
        }
        return result;
    }

    private Map<String, String> resolveFieldTypes(String namespace, String intentName,
                                                  Map<String, String> extractedFields) {
        java.util.LinkedHashMap<String, String> fieldTypes = new java.util.LinkedHashMap<>();
        var                                     schemaOpt  = templateRegistry.schema(namespace, intentName);
        if (schemaOpt.isEmpty()) {return null;}
        var schema = schemaOpt.get();
        for (String fieldName : extractedFields.keySet()) {
            io.casehub.yaml.core.resolver.VariableConstraint constraint = schema.variables().get(fieldName);
            if (constraint != null) {
                fieldTypes.put(fieldName, VariableConstraintMapper.toSlotTypeName(constraint));
            } else {
                fieldTypes.put(fieldName, "ANY");
            }
        }
        return fieldTypes;
    }

    private static int countFixedWords(String templatePattern, java.util.Set<String> fieldNames) {
        String stripped = templatePattern;
        for (String name : fieldNames) {
            stripped = stripped.replace("{" + name + "}", " ");
        }
        return (int) java.util.Arrays.stream(stripped.trim().split("\\s+"))
                                     .filter(w -> !w.isBlank())
                                     .count();
    }

    private static boolean hasAdjacentUnconstrainedSlots(String templatePattern, Map<String, String> fieldTypes) {
        java.util.regex.Matcher m          = java.util.regex.Pattern.compile("\\{(\\w+)\\}").matcher(templatePattern);
        java.util.List<String>  slotNames  = new java.util.ArrayList<>();
        java.util.List<Integer> slotEnds   = new java.util.ArrayList<>();
        java.util.List<Integer> slotStarts = new java.util.ArrayList<>();
        while (m.find()) {
            slotNames.add(m.group(1));
            slotStarts.add(m.start());
            slotEnds.add(m.end());
        }
        for (int i = 0; i < slotNames.size() - 1; i++) {
            String between = templatePattern.substring(slotEnds.get(i), slotStarts.get(i + 1)).trim();
            if (between.isEmpty()) {
                String type1 = fieldTypes.getOrDefault(slotNames.get(i), "ANY");
                String type2 = fieldTypes.getOrDefault(slotNames.get(i + 1), "ANY");
                if (UNCONSTRAINED_TYPES.contains(type1) && UNCONSTRAINED_TYPES.contains(type2)) {
                    return true;
                }
            }
        }
        return false;
    }

    private boolean hasTemplateCollision(String namespace, String intentName, String templatePattern,
                                         io.casehub.platform.api.nlp.ManagedVariationCorpus corpus) {
        java.util.List<String> candidateSkeleton = extractSkeleton(templatePattern);
        for (String canonical : corpus.allCanonicals()) {
            if (canonical.equals(intentName)) {continue;}
            for (String existing : corpus.allTemplates(canonical)) {
                if (candidateSkeleton.equals(extractSkeleton(existing))) {
                    LOG.warning("Template collision — '" + templatePattern
                                + "' for '" + intentName + "' collides with '"
                                + canonical + "'");
                    return true;
                }
            }
        }
        return false;
    }

    private static java.util.List<String> extractSkeleton(String templatePattern) {
        java.util.List<String>  skeleton = new java.util.ArrayList<>();
        java.util.regex.Matcher m        = java.util.regex.Pattern.compile("\\{\\w+\\}").matcher(templatePattern);
        int                     lastEnd  = 0;
        while (m.find()) {
            String before = templatePattern.substring(lastEnd, m.start()).trim();
            if (!before.isEmpty()) {
                for (String word : before.split("\\s+")) {
                    skeleton.add("L:" + word.toLowerCase());
                }
            }
            skeleton.add("S");
            lastEnd = m.end();
        }
        String trailing = templatePattern.substring(lastEnd).trim();
        if (!trailing.isEmpty()) {
            for (String word : trailing.split("\\s+")) {
                skeleton.add("L:" + word.toLowerCase());
            }
        }
        return skeleton;
    }


    @Override
    public void confirmComposed(IntentResolution.Composed composed, String originalText) {
        IntentFeedback.super.confirmComposed(composed, originalText);

        List<ResolvedStep> steps = composed.clauses().stream()
                                           .filter(c -> c.resolution() instanceof IntentResolution.Resolved)
                                           .map(c -> {
                                               var resolved = (IntentResolution.Resolved) c.resolution();
                                               return new ResolvedStep(
                                                       resolved.intent(), c.clauseText(), resolved.extractedFields());
                                           })
                                           .toList();

        if (steps.size() >= 2) {
            String namespace = steps.get(0).intent().namespace();
            try {
                sessionReporter.reportSession(namespace, steps, composed.mode());
            } catch (Exception e) {
                LOG.log(Level.WARNING, "CompositionObserver reporting failed", e);
            }
        }
    }

    @Override
    public void reject(final IntentResolution.Resolved resolved, final String originalText) {
        Objects.requireNonNull(resolved, "resolved");
        Objects.requireNonNull(originalText, "originalText");

        if (resolved.patternIndex() >= 0) {
            rejectedEvent.fireAsync(new VariationRejectedEvent(
                    resolved.intent().namespace(),
                    resolved.intent().name(),
                    resolved.patternIndex(),
                    originalText));
        }
    }
}
