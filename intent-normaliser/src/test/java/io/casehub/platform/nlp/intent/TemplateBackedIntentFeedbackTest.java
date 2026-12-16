package io.casehub.platform.nlp.intent;

import io.casehub.platform.api.nlp.AtomicIntent;
import io.casehub.platform.api.nlp.ConfidenceScore;
import io.casehub.platform.api.nlp.IntentFeedback;
import io.casehub.platform.api.nlp.IntentResolution;
import io.casehub.template.registry.TemplateMatch;
import io.casehub.template.registry.VariationConfirmedEvent;
import io.casehub.template.registry.VariationLiteralRegisteredEvent;
import io.casehub.template.registry.VariationRejectedEvent;
import jakarta.enterprise.event.Event;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletionStage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

class TemplateBackedIntentFeedbackTest {

    private StubVariationCorpusRegistry corpusRegistry;
    private StubTemplateRegistry templateRegistry;
    private InMemoryVariationCorpus bankingCorpus;
    private IntentFeedback feedback;
    private RecordingEvent<VariationConfirmedEvent> confirmedEvents;
    private RecordingEvent<VariationRejectedEvent> rejectedEvents;
    private RecordingEvent<VariationLiteralRegisteredEvent> variationRegisteredEvents;

    @BeforeEach
    void setUp() {
        bankingCorpus = new InMemoryVariationCorpus();
        corpusRegistry = new StubVariationCorpusRegistry();
        corpusRegistry.register("banking", bankingCorpus);
        templateRegistry = new StubTemplateRegistry();
        templateRegistry.willMatchStructurally(new TemplateMatch.Unmatched("no match"));
        confirmedEvents = new RecordingEvent<>();
        rejectedEvents = new RecordingEvent<>();
        variationRegisteredEvents = new RecordingEvent<>();
        feedback = new TemplateBackedIntentFeedback(corpusRegistry, templateRegistry,
                new IntentMetrics(), confirmedEvents, rejectedEvents,
                new RecordingEvent<>(), variationRegisteredEvents,
                (ns, steps, mode) -> {},
                v -> corpusRegistry.resolve(v.corpus()).ifPresent(c -> c.register(v.canonical(), java.util.Set.of(v.surfaceForm()))));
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

    @Test
    void confirmRejectsVariationThatCollidesWithDifferentIntent() {
        templateRegistry.willMatchStructurally(new TemplateMatch.Matched(
                "banking", "transfer-funds", 0, Map.of(), 0.95, 1L));

        var resolved = new IntentResolution.Resolved(
                new AtomicIntent("check-balance", "banking", Set.of()),
                ConfidenceScore.of(0.92),
                Map.of());

        feedback.confirm(resolved, "transfer 500 to savings");

        assertThat(bankingCorpus.variationsOf("check-balance")).isEmpty();
    }

    @Test
    void confirmAllowsVariationThatMatchesSameIntent() {
        templateRegistry.willMatchStructurally(new TemplateMatch.Matched(
                "banking", "check-balance", 0, Map.of(), 0.95, 1L));

        var resolved = new IntentResolution.Resolved(
                new AtomicIntent("check-balance", "banking", Set.of()),
                ConfidenceScore.of(0.92),
                Map.of());

        feedback.confirm(resolved, "show me my balance");

        assertThat(bankingCorpus.variationsOf("check-balance"))
                .contains("show me my balance");
    }

    @Test
    void confirmFiresVariationConfirmedEventForStructuralMatch() {
        var resolved = new IntentResolution.Resolved(
                new AtomicIntent("check-balance", "banking", Set.of("accountId")),
                ConfidenceScore.of(0.92),
                Map.of("accountId", "12345"),
                2);

        feedback.confirm(resolved, "show me my balance for 12345");

        assertThat(confirmedEvents.fired).hasSize(1);
        VariationConfirmedEvent event = confirmedEvents.fired.get(0);
        assertThat(event.namespace()).isEqualTo("banking");
        assertThat(event.templateName()).isEqualTo("check-balance");
        assertThat(event.patternIndex()).isEqualTo(2);
        assertThat(event.originalText()).isEqualTo("show me my balance for 12345");
        assertThat(event.extractedFields()).containsEntry("accountId", "12345");
    }

    @Test
    void confirmDoesNotFireEventForLlmFallback() {
        var resolved = new IntentResolution.Resolved(
                new AtomicIntent("check-balance", "banking", Set.of()),
                ConfidenceScore.of(0.92),
                Map.of());

        feedback.confirm(resolved, "show my balance");

        assertThat(confirmedEvents.fired).isEmpty();
    }

    @Test
    void rejectFiresVariationRejectedEventForStructuralMatch() {
        var resolved = new IntentResolution.Resolved(
                new AtomicIntent("check-balance", "banking", Set.of()),
                ConfidenceScore.of(0.92),
                Map.of(),
                1);

        feedback.reject(resolved, "wrong intent");

        assertThat(rejectedEvents.fired).hasSize(1);
        VariationRejectedEvent event = rejectedEvents.fired.get(0);
        assertThat(event.namespace()).isEqualTo("banking");
        assertThat(event.templateName()).isEqualTo("check-balance");
        assertThat(event.patternIndex()).isEqualTo(1);
    }

    @Test
    void rejectDoesNotFireEventForLlmFallback() {
        var resolved = new IntentResolution.Resolved(
                new AtomicIntent("check-balance", "banking", Set.of()),
                ConfidenceScore.of(0.92),
                Map.of());

        feedback.reject(resolved, "wrong intent");

        assertThat(rejectedEvents.fired).isEmpty();
    }


    @Test
    void confirmRoutesToPendingHandlerWhenApprovalRequired() {
        templateRegistry.setNamespaceConfig("banking",
                                            new io.casehub.template.registry.NamespaceMatchConfig(false, false,
                                                                                                  io.casehub.template.registry.NamespaceMatchConfig.LiteralMode.LEMMA, true));

        List<io.casehub.platform.api.nlp.PendingVariation> submitted = new ArrayList<>();
        var approvalFeedback = new TemplateBackedIntentFeedback(corpusRegistry, templateRegistry,
                                                                new IntentMetrics(), confirmedEvents, rejectedEvents,
                                                                new RecordingEvent<>(), new RecordingEvent<>(),
                                                                (ns, steps, mode) -> {},
                                                                submitted::add);

        var resolved = new IntentResolution.Resolved(
                new AtomicIntent("check-balance", "banking", Set.of()),
                ConfidenceScore.of(0.92),
                Map.of());

        approvalFeedback.confirm(resolved, "show me my balance");

        assertThat(submitted).hasSize(1);
        assertThat(submitted.get(0).corpus()).isEqualTo("banking");
        assertThat(submitted.get(0).canonical()).isEqualTo("check-balance");
        assertThat(submitted.get(0).surfaceForm()).isEqualTo("show me my balance");
        assertThat(submitted.get(0).source()).isEqualTo(io.casehub.platform.api.nlp.VariationSource.CONFIRMED);

        assertThat(bankingCorpus.variationsOf("check-balance")).isEmpty();
    }

    @Test
    void confirmFiresVariationLiteralRegisteredEvent() {
        var resolved = new IntentResolution.Resolved(
                new AtomicIntent("check-balance", "banking", Set.of()),
                ConfidenceScore.of(0.92),
                Map.of());

        feedback.confirm(resolved, "show me my balance");

        assertThat(variationRegisteredEvents.fired).hasSize(1);
        VariationLiteralRegisteredEvent event = variationRegisteredEvents.fired.get(0);
        assertThat(event.namespace()).isEqualTo("banking");
        assertThat(event.intentName()).isEqualTo("check-balance");
        assertThat(event.pattern()).isEqualTo("show me my balance");
    }

    @Test
    void confirmDoesNotFireVariationLiteralEventWhenCollision() {
        templateRegistry.willMatchStructurally(new TemplateMatch.Matched(
                "banking", "transfer-funds", 0, Map.of(), 0.95, 1L));

        var resolved = new IntentResolution.Resolved(
                new AtomicIntent("check-balance", "banking", Set.of()),
                ConfidenceScore.of(0.92),
                Map.of());

        feedback.confirm(resolved, "transfer 500 to savings");

        assertThat(variationRegisteredEvents.fired).isEmpty();
    }

    @Test
    void confirmDoesNotFireVariationLiteralEventWhenApprovalRequired() {
        templateRegistry.setNamespaceConfig("banking",
                                            new io.casehub.template.registry.NamespaceMatchConfig(false, false,
                                                                                                  io.casehub.template.registry.NamespaceMatchConfig.LiteralMode.LEMMA, true));

        List<io.casehub.platform.api.nlp.PendingVariation> submitted = new ArrayList<>();
        var approvalFeedback = new TemplateBackedIntentFeedback(corpusRegistry, templateRegistry,
                                                                new IntentMetrics(), confirmedEvents, rejectedEvents,
                                                                new RecordingEvent<>(), variationRegisteredEvents,
                                                                (ns, steps, mode) -> {},
                                                                submitted::add);

        var resolved = new IntentResolution.Resolved(
                new AtomicIntent("check-balance", "banking", Set.of()),
                ConfidenceScore.of(0.92),
                Map.of());

        approvalFeedback.confirm(resolved, "show me my balance");

        assertThat(variationRegisteredEvents.fired).isEmpty();
    }

    static class RecordingEvent<T> implements Event<T> {
        final List<T> fired = new ArrayList<>();

        @Override public void fire(T event) { fired.add(event); }
        @Override public <U extends T> CompletionStage<U> fireAsync(U event) { fired.add(event); return java.util.concurrent.CompletableFuture.completedFuture(event); }
        @Override public <U extends T> CompletionStage<U> fireAsync(U event, jakarta.enterprise.event.NotificationOptions options) { return fireAsync(event); }
        @Override public Event<T> select(java.lang.annotation.Annotation... qualifiers) { return this; }
        @Override public <U extends T> Event<U> select(Class<U> subtype, java.lang.annotation.Annotation... qualifiers) { throw new UnsupportedOperationException(); }
        @Override public <U extends T> Event<U> select(jakarta.enterprise.util.TypeLiteral<U> subtype, java.lang.annotation.Annotation... qualifiers) { throw new UnsupportedOperationException(); }
    }


}
