package io.casehub.platform.nlp.intent;

import io.casehub.platform.api.nlp.CompositionMode;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.List;
import static org.assertj.core.api.Assertions.*;

class CompositionEvaluatorTest {

    private static CompoundCandidate testCandidate() {
        return new CompoundCandidate("id-1", "banking", "t1",
            List.of(new ComponentRef("check-balance", 0), new ComponentRef("transfer-funds", 1)),
            CompositionMode.SEQUENTIAL, CandidateScores.initial(2, Instant.now()),
            CandidateState.ACTIVE, 0, java.util.Set.of(), Instant.now(), Instant.now());
    }

    @Test
    void evaluateReturnsCoherenceAndDistinctiveness() {
        String llmResponse = """
            {"coherence": 0.85, "distinctiveness": 0.72, \
            "suggestedName": "balance-check-and-transfer", \
            "suggestedBoundary": ["check-balance", "transfer-funds"]}""";

        var evaluator = new CompositionEvaluator((sys, user, timeout) -> llmResponse);

        CompoundEvaluation result = evaluator.evaluate(testCandidate());

        assertThat(result).isNotNull();
        assertThat(result.coherence()).isEqualTo(0.85);
        assertThat(result.distinctiveness()).isEqualTo(0.72);
        assertThat(result.suggestedName()).isEqualTo("balance-check-and-transfer");
        assertThat(result.suggestedBoundary()).containsExactly("check-balance", "transfer-funds");
    }

    @Test
    void evaluateHandlesMarkdownWrappedJson() {
        String llmResponse = """
            ```json
            {"coherence": 0.9, "distinctiveness": 0.8, "suggestedName": "test", "suggestedBoundary": []}
            ```""";

        var evaluator = new CompositionEvaluator((sys, user, timeout) -> llmResponse);
        CompoundEvaluation result = evaluator.evaluate(testCandidate());

        assertThat(result).isNotNull();
        assertThat(result.coherence()).isEqualTo(0.9);
    }

    @Test
    void evaluateHandlesLlmExceptionGracefully() {
        var evaluator = new CompositionEvaluator((sys, user, timeout) -> {
            throw new RuntimeException("LLM unavailable");
        });

        CompoundEvaluation result = evaluator.evaluate(testCandidate());
        assertThat(result).isNull();
    }

    @Test
    void evaluateHandlesEmptyResponseGracefully() {
        var evaluator = new CompositionEvaluator((sys, user, timeout) -> "");

        CompoundEvaluation result = evaluator.evaluate(testCandidate());
        assertThat(result).isNull();
    }

    @Test
    void evaluateHandlesNullResponseGracefully() {
        var evaluator = new CompositionEvaluator((sys, user, timeout) -> null);

        CompoundEvaluation result = evaluator.evaluate(testCandidate());
        assertThat(result).isNull();
    }

    @Test
    void parseHandlesInvalidJson() {
        CompoundEvaluation result = CompositionEvaluator.parseEvaluation("not json at all");
        assertThat(result).isNull();
    }
}
