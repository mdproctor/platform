package io.casehub.platform.nlp.intent;

import io.casehub.platform.api.nlp.AtomicIntent;
import io.casehub.platform.api.nlp.ConfidenceScore;
import io.casehub.platform.api.nlp.IntentFeedback;
import io.casehub.platform.api.nlp.IntentResolution;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

class TemplateBackedIntentFeedbackTest {

    private StubVariationCorpusRegistry corpusRegistry;
    private InMemoryVariationCorpus bankingCorpus;
    private IntentFeedback feedback;

    @BeforeEach
    void setUp() {
        bankingCorpus = new InMemoryVariationCorpus();
        corpusRegistry = new StubVariationCorpusRegistry();
        corpusRegistry.register("banking", bankingCorpus);
        feedback = new TemplateBackedIntentFeedback(corpusRegistry);
    }

    @Test
    void confirmRegistersVariationInCorpus() {
        var resolved = new IntentResolution.Resolved(
                new AtomicIntent("check-balance", "banking", Set.of("accountId")),
                ConfidenceScore.of(0.92),
                Map.of("accountId", "12345"));

        feedback.confirm(resolved, "show me my balance for 12345");

        assertThat(bankingCorpus.variationsOf("check-balance"))
                .contains("show me my balance for 12345");
    }

    @Test
    void confirmWithUnknownNamespaceDoesNotThrow() {
        var resolved = new IntentResolution.Resolved(
                new AtomicIntent("greet", "unknown-ns", Set.of()),
                ConfidenceScore.of(0.95),
                Map.of());

        assertThatCode(() -> feedback.confirm(resolved, "hello there"))
                .doesNotThrowAnyException();
    }

    @Test
    void confirmMergesWithExistingVariations() {
        bankingCorpus.register("check-balance", Set.of("what is my balance"));

        var resolved = new IntentResolution.Resolved(
                new AtomicIntent("check-balance", "banking", Set.of()),
                ConfidenceScore.of(0.90),
                Map.of());

        feedback.confirm(resolved, "show my balance");

        assertThat(bankingCorpus.variationsOf("check-balance"))
                .containsExactlyInAnyOrder("what is my balance", "show my balance");
    }
}
