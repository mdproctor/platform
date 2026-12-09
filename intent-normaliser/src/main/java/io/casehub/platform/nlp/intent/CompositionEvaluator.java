package io.casehub.platform.nlp.intent;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.logging.Level;
import java.util.logging.Logger;

public class CompositionEvaluator {

    private static final Logger LOG = Logger.getLogger(CompositionEvaluator.class.getName());
    private static final ObjectMapper MAPPER = new ObjectMapper();

    @FunctionalInterface
    public interface LlmInvoker {
        String invoke(String systemPrompt, String userPrompt, Duration timeout);
    }

    private final LlmInvoker llmInvoker;

    public CompositionEvaluator(LlmInvoker llmInvoker) {
        this.llmInvoker = Objects.requireNonNull(llmInvoker);
    }

    public CompoundEvaluation evaluate(CompoundCandidate candidate) {
        try {
            String systemPrompt = buildSystemPrompt();
            String userPrompt = buildUserPrompt(candidate);
            String text = llmInvoker.invoke(systemPrompt, userPrompt, Duration.ofSeconds(30));
            if (text == null || text.isBlank()) return null;
            return parseEvaluation(text);
        } catch (Exception e) {
            LOG.log(Level.WARNING, "LLM evaluation failed for candidate " + candidate.id(), e);
            return null;
        }
    }

    private static String buildSystemPrompt() {
        return "You evaluate compound intent candidates for promotion to atomic intents. "
            + "Return JSON only, no markdown: {\"coherence\": 0.0-1.0, \"distinctiveness\": 0.0-1.0, "
            + "\"suggestedName\": \"string\", \"suggestedBoundary\": [\"intentName1\", \"intentName2\"]}";
    }

    private static String buildUserPrompt(CompoundCandidate candidate) {
        var names = candidate.components().stream()
            .map(ComponentRef::intentName).toList();
        return "Evaluate this compound intent: " + names
            + " (mode: " + candidate.mode()
            + ", frequency: " + candidate.scores().frequency()
            + ", namespace: " + candidate.namespace() + ")";
    }

    @SuppressWarnings("unchecked")
    static CompoundEvaluation parseEvaluation(String json) {
        json = json.strip();
        if (json.startsWith("```")) {
            json = json.replaceAll("```json\\s*", "").replaceAll("```\\s*$", "").strip();
        }
        try {
            var tree = MAPPER.readTree(json);
            double coherence = tree.path("coherence").asDouble(0.0);
            double distinctiveness = tree.path("distinctiveness").asDouble(0.0);
            String name = tree.path("suggestedName").asText("");
            List<String> boundary = List.of();
            if (tree.has("suggestedBoundary") && tree.get("suggestedBoundary").isArray()) {
                boundary = MAPPER.convertValue(tree.get("suggestedBoundary"),
                    MAPPER.getTypeFactory().constructCollectionType(List.class, String.class));
            }
            return new CompoundEvaluation(coherence, distinctiveness, name, boundary);
        } catch (Exception e) {
            LOG.log(Level.WARNING, "Failed to parse LLM evaluation response: " + json, e);
            return null;
        }
    }
}
