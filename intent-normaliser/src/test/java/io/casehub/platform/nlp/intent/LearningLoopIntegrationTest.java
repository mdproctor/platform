package io.casehub.platform.nlp.intent;

import io.casehub.platform.api.nlp.AtomicIntent;
import io.casehub.platform.api.nlp.ConfidenceScore;
import io.casehub.platform.api.nlp.IntentResolution;
import io.casehub.platform.api.nlp.ManagedVariationCorpus;
import io.casehub.platform.nlp.InMemoryCalibrationCounterStore;
import io.casehub.platform.nlp.InMemoryManagedVariationCorpus;
import io.casehub.template.registry.TemplateMatch;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class LearningLoopIntegrationTest {

    private static final String NS = "banking";
    private static final String INTENT = "check-balance";
    private static final String PHRASE = "check my account balance";

    private StubVariationCorpusRegistry corpusRegistry;
    private ManagedVariationCorpus corpus;
    private TemplateBackedIntentFeedback feedback;

    @BeforeEach
    void setUp() {
        corpus = new InMemoryManagedVariationCorpus();
        corpusRegistry = new StubVariationCorpusRegistry();
        corpusRegistry.register(NS, corpus);

        var templateRegistry = new StubTemplateRegistry();
        templateRegistry.willMatchStructurally(new TemplateMatch.Unmatched(""));
        feedback = new TemplateBackedIntentFeedback(corpusRegistry, templateRegistry, new IntentMetrics(),
                new TemplateBackedIntentFeedbackTest.RecordingEvent<>(), new TemplateBackedIntentFeedbackTest.RecordingEvent<>(),
                new TemplateBackedIntentFeedbackTest.RecordingEvent<>(), new TemplateBackedIntentFeedbackTest.RecordingEvent<>(),
                (ns, steps, mode) -> {},
                v -> corpusRegistry.resolve(v.corpus()).ifPresent(c -> c.register(v.canonical(), java.util.Set.of(v.surfaceForm()))));
    }

    @Test
    void confirmRegistersVariationInCorpus() {
        var resolved = new IntentResolution.Resolved(
                new AtomicIntent(INTENT, NS, Set.of()),
                ConfidenceScore.of(0.92),
                Map.of());

        feedback.confirm(resolved, PHRASE);

        assertThat(corpus.variationsOf(INTENT)).contains(PHRASE);
    }

    @Test
    void confirmedVariationIsLookupable() {
        var resolved = new IntentResolution.Resolved(
                new AtomicIntent(INTENT, NS, Set.of()),
                ConfidenceScore.of(0.96),
                Map.of());

        feedback.confirm(resolved, PHRASE);

        assertThat(corpus.lookup(PHRASE)).contains(INTENT);
    }

    @Test
    void unconfirmedResolutionLeavesCorpusEmpty() {
        assertThat(corpus.variationsOf(INTENT)).isEmpty();
        assertThat(corpus.lookup(PHRASE)).isEmpty();
    }

    @Test
    void missingCorpusDoesNotThrow() {
        var emptyRegistry = new StubVariationCorpusRegistry();
        var noCollisionRegistry = new StubTemplateRegistry();
        noCollisionRegistry.willMatchStructurally(new TemplateMatch.Unmatched(""));
        var feedbackNoCorpus = new TemplateBackedIntentFeedback(
                emptyRegistry, noCollisionRegistry, new IntentMetrics(),
                new TemplateBackedIntentFeedbackTest.RecordingEvent<>(), new TemplateBackedIntentFeedbackTest.RecordingEvent<>(),
                new TemplateBackedIntentFeedbackTest.RecordingEvent<>(), new TemplateBackedIntentFeedbackTest.RecordingEvent<>(),
                (ns, steps, mode) -> {},
                v -> {});

        var resolved = new IntentResolution.Resolved(
                new AtomicIntent(INTENT, NS, Set.of()),
                ConfidenceScore.of(0.96),
                Map.of());

        feedbackNoCorpus.confirm(resolved, PHRASE);

        assertThat(corpus.variationsOf(INTENT)).isEmpty();
    }

    @Test
    void calibrationStoreRecordingAffectsThresholds() {
        var counterStore = new InMemoryCalibrationCounterStore();
        var calibrationStore = new AdaptiveCalibrationStore(counterStore);

        assertThat(calibrationStore.current(NS).autoThreshold()).isEqualTo(0.95);

        for (int i = 0; i < 60; i++) {
            calibrationStore.recordOutcome(NS, ConfidenceScore.ConfidenceBand.AUTO_EXECUTE, true);
        }
        for (int i = 0; i < 40; i++) {
            calibrationStore.recordOutcome(NS, ConfidenceScore.ConfidenceBand.AUTO_EXECUTE, false);
        }

        assertThat(calibrationStore.current(NS).autoThreshold()).isGreaterThan(0.95);
    }

    @Test
    void fullCycleConfirmThenLookup() {
        var resolved = new IntentResolution.Resolved(
                new AtomicIntent(INTENT, NS, Set.of("account")),
                ConfidenceScore.of(0.97),
                Map.of("account", "savings"));

        feedback.confirm(resolved, PHRASE);

        assertThat(corpus.lookup(PHRASE))
                .as("After confirmation, the phrase maps to the canonical intent")
                .contains(INTENT);

        assertThat(corpus.variationsOf(INTENT))
                .as("The phrase is a registered variation of the intent")
                .contains(PHRASE);
    }

    @Test
    void multiplePhrasesForSameIntent() {
        var intent = new AtomicIntent(INTENT, NS, Set.of());

        feedback.confirm(new IntentResolution.Resolved(
                intent, ConfidenceScore.of(0.96), Map.of()), "what is my balance");
        feedback.confirm(new IntentResolution.Resolved(
                intent, ConfidenceScore.of(0.93), Map.of()), "show me my balance");

        assertThat(corpus.variationsOf(INTENT))
                .containsExactlyInAnyOrder("what is my balance", "show me my balance");
    }
}
