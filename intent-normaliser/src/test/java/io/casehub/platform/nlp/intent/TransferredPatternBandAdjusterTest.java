package io.casehub.platform.nlp.intent;

import io.casehub.platform.api.nlp.BandAdjustmentContext;
import io.casehub.platform.api.nlp.ConfidenceScore.ConfidenceBand;
import io.casehub.platform.nlp.InMemoryManagedVariationCorpus;
import io.casehub.template.registry.TemplateSchema;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static io.casehub.platform.api.nlp.ConfidenceScore.ConfidenceBand.AUTO_EXECUTE;
import static io.casehub.platform.api.nlp.ConfidenceScore.ConfidenceBand.CONFIRM;
import static io.casehub.platform.api.nlp.ConfidenceScore.ConfidenceBand.ESCALATE;
import static org.junit.jupiter.api.Assertions.assertEquals;

class TransferredPatternBandAdjusterTest {

    private static final String NS = "billing";
    private static final String INTENT = "cancel-subscription";

    private StubVariationCorpusRegistry corpusRegistry;
    private StubTemplateRegistry templateRegistry;
    private TransferredPatternBandAdjuster adjuster;

    @BeforeEach
    void setUp() {
        corpusRegistry = new StubVariationCorpusRegistry();
        templateRegistry = new StubTemplateRegistry();
        adjuster = new TransferredPatternBandAdjuster(templateRegistry, corpusRegistry);
    }

    @Test
    void capsTransferredPatternAtConfirm() {
        var transferredCorpus = new InMemoryManagedVariationCorpus();
        transferredCorpus.register(INTENT, Set.of("cancel my ${subscriptionId}"));
        corpusRegistry.register(NS + ":transferred", transferredCorpus);

        templateRegistry.addSchema(new TemplateSchema(NS, INTENT, List.of(
                "cancel ${subscriptionId}",
                "cancel my ${subscriptionId}",
                "drop ${subscriptionId}"
        ), Map.of(), List.of()));

        var ctx = new BandAdjustmentContext("user-1", INTENT, NS, 1);

        assertEquals(CONFIRM, adjuster.adjust(AUTO_EXECUTE, ctx));
    }

    @Test
    void doesNotCapLocalPattern() {
        var transferredCorpus = new InMemoryManagedVariationCorpus();
        transferredCorpus.register(INTENT, Set.of("cancel my ${subscriptionId}"));
        corpusRegistry.register(NS + ":transferred", transferredCorpus);

        templateRegistry.addSchema(new TemplateSchema(NS, INTENT, List.of(
                "cancel ${subscriptionId}",
                "cancel my ${subscriptionId}"
        ), Map.of(), List.of()));

        var ctx = new BandAdjustmentContext("user-1", INTENT, NS, 0);

        assertEquals(AUTO_EXECUTE, adjuster.adjust(AUTO_EXECUTE, ctx));
    }

    @Test
    void passesThroughWhenPatternIndexNegative() {
        var ctx = new BandAdjustmentContext("user-1", INTENT, NS, -1);

        assertEquals(AUTO_EXECUTE, adjuster.adjust(AUTO_EXECUTE, ctx));
    }

    @Test
    void passesThroughWhenNoTransferredCorpus() {
        templateRegistry.addSchema(new TemplateSchema(NS, INTENT, List.of("cancel ${subscriptionId}"), Map.of(), List.of()));
        var ctx = new BandAdjustmentContext("user-1", INTENT, NS, 0);

        assertEquals(AUTO_EXECUTE, adjuster.adjust(AUTO_EXECUTE, ctx));
    }

    @Test
    void passesThroughConfirmBandUnchanged() {
        var transferredCorpus = new InMemoryManagedVariationCorpus();
        transferredCorpus.register(INTENT, Set.of("cancel my ${subscriptionId}"));
        corpusRegistry.register(NS + ":transferred", transferredCorpus);

        templateRegistry.addSchema(new TemplateSchema(NS, INTENT, List.of("cancel my ${subscriptionId}"), Map.of(), List.of()));

        var ctx = new BandAdjustmentContext("user-1", INTENT, NS, 0);

        assertEquals(CONFIRM, adjuster.adjust(CONFIRM, ctx));
    }

    @Test
    void passesThroughEscalateBandUnchanged() {
        var ctx = new BandAdjustmentContext("user-1", INTENT, NS, 0);

        assertEquals(ESCALATE, adjuster.adjust(ESCALATE, ctx));
    }
}
