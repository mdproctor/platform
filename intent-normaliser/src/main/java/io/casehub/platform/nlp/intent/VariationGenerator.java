package io.casehub.platform.nlp.intent;

import io.casehub.platform.api.nlp.CompositionMode;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

public class VariationGenerator {
    private static final com.fasterxml.jackson.databind.ObjectMapper MAPPER = new com.fasterxml.jackson.databind.ObjectMapper();
    private static final java.util.logging.Logger                    LOG    = java.util.logging.Logger.getLogger(VariationGenerator.class.getName());
    private final        CompositionEvaluator.LlmInvoker             llmInvoker;

    public VariationGenerator() {this(null);}

    public VariationGenerator(CompositionEvaluator.LlmInvoker llmInvoker) {
        this.llmInvoker = llmInvoker;
    }

    public List<String> llmGenerate(CompoundCandidate candidate, String suggestedName) {
        if (llmInvoker == null) {return List.of();}
        var names = candidate.components().stream().map(ComponentRef::intentName).toList();
        String systemPrompt = "Generate 5-10 natural language phrasings for a compound intent. "
                              + "Return a JSON array of strings only, no markdown.";
        String userPrompt = "Compound intent '" + suggestedName + "' combines: " + names
                            + " (mode: " + candidate.mode() + "). Generate natural phrasings a user would say.";
        try {
            String response = llmInvoker.invoke(systemPrompt, userPrompt, java.time.Duration.ofSeconds(30));
            return parseVariations(response);
        } catch (Exception e) {
            LOG.log(java.util.logging.Level.WARNING, "LLM variation generation failed", e);
            return List.of();
        }
    }

    private static List<String> parseVariations(String json) {
        if (json == null || json.isBlank()) {return List.of();}
        json = json.strip();
        if (json.startsWith("```")) {
            json = json.replaceAll("```json\\s*", "").replaceAll("```\\s*$", "").strip();
        }
        try {
            return MAPPER.readValue(json, MAPPER.getTypeFactory()
                                                .constructCollectionType(List.class, String.class));
        } catch (Exception e) {
            LOG.log(java.util.logging.Level.WARNING, "Failed to parse LLM variations: " + json, e);
            return List.of();
        }
    }


    private static final List<String> SEQUENTIAL_CONNECTORS = List.of(" then ", " after that ", " followed by ");
    private static final List<String> UNORDERED_CONNECTORS = List.of(" and ", " plus ", " as well as ");

    public List<String> combinatorial(List<Set<String>> componentVariations, CompositionMode mode) {
        List<String> connectors = mode == CompositionMode.SEQUENTIAL
            ? SEQUENTIAL_CONNECTORS : UNORDERED_CONNECTORS;

        if (componentVariations.size() < 2) return List.of();

        List<String> results = new ArrayList<>();
        for (String left : componentVariations.get(0)) {
            for (String right : componentVariations.get(1)) {
                for (String connector : connectors) {
                    results.add(left + connector + right);
                }
            }
        }

        for (int i = 2; i < componentVariations.size(); i++) {
            List<String> extended = new ArrayList<>();
            for (String prefix : results) {
                for (String next : componentVariations.get(i)) {
                    extended.add(prefix + connectors.get(0) + next);
                }
            }
            results = extended;
        }

        return List.copyOf(results);
    }
}
