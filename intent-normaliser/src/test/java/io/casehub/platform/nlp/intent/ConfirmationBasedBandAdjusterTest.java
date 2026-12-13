package io.casehub.platform.nlp.intent;

import io.casehub.platform.api.nlp.BandAdjustmentContext;
import io.casehub.platform.api.nlp.BandAdjustmentConfig;
import io.casehub.platform.api.nlp.ConfirmationDecision;
import io.casehub.platform.api.nlp.ConfirmationRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static io.casehub.platform.api.nlp.ConfidenceScore.ConfidenceBand.AUTO_EXECUTE;
import static io.casehub.platform.api.nlp.ConfidenceScore.ConfidenceBand.CONFIRM;
import static io.casehub.platform.api.nlp.ConfidenceScore.ConfidenceBand.ESCALATE;
import static org.junit.jupiter.api.Assertions.assertEquals;

class ConfirmationBasedBandAdjusterTest {

    private static final String PRINCIPAL = "user-1";
    private static final String INTENT = "transfer";
    private static final String NS = "banking";

    private InMemoryConfirmationHistoryStore store;
    private ConfirmationBasedBandAdjuster adjuster;

    @BeforeEach
    void setUp() {
        store = new InMemoryConfirmationHistoryStore();
        adjuster = new ConfirmationBasedBandAdjuster(store, ns -> BandAdjustmentConfig.DEFAULT);
    }

    @Test
    void noHistoryReturnsBaseBand() {
        assertEquals(CONFIRM, adjuster.adjust(CONFIRM, new BandAdjustmentContext(PRINCIPAL, INTENT, NS)));
        assertEquals(AUTO_EXECUTE, adjuster.adjust(AUTO_EXECUTE, new BandAdjustmentContext(PRINCIPAL, INTENT, NS)));
        assertEquals(ESCALATE, adjuster.adjust(ESCALATE, new BandAdjustmentContext(PRINCIPAL, INTENT, NS)));
    }

    @Test
    void consecutiveConfirmationsPromoteConfirmToAutoExecute() {
        recordDecisions(5, ConfirmationDecision.CONFIRMED);

        assertEquals(AUTO_EXECUTE, adjuster.adjust(CONFIRM, new BandAdjustmentContext(PRINCIPAL, INTENT, NS)));
    }

    @Test
    void insufficientConfirmationsDoNotPromote() {
        recordDecisions(4, ConfirmationDecision.CONFIRMED);

        assertEquals(CONFIRM, adjuster.adjust(CONFIRM, new BandAdjustmentContext(PRINCIPAL, INTENT, NS)));
    }

    @Test
    void rejectionBreaksConsecutiveRunAndBlocksPromotion() {
        recordDecisions(3, ConfirmationDecision.CONFIRMED);
        recordDecisions(1, ConfirmationDecision.REJECTED);
        recordDecisions(4, ConfirmationDecision.CONFIRMED);

        assertEquals(CONFIRM, adjuster.adjust(CONFIRM, new BandAdjustmentContext(PRINCIPAL, INTENT, NS)));
    }

    @Test
    void recoveryAfterRejectionRequiresFullConsecutiveWindow() {
        recordDecisions(3, ConfirmationDecision.CONFIRMED);
        recordDecisions(1, ConfirmationDecision.REJECTED);
        recordDecisions(5, ConfirmationDecision.CONFIRMED);

        assertEquals(AUTO_EXECUTE, adjuster.adjust(CONFIRM, new BandAdjustmentContext(PRINCIPAL, INTENT, NS)));
    }

    @Test
    void singleRejectionDemotesAutoExecuteToConfirm() {
        recordDecisions(1, ConfirmationDecision.REJECTED);

        assertEquals(CONFIRM, adjuster.adjust(AUTO_EXECUTE, new BandAdjustmentContext(PRINCIPAL, INTENT, NS)));
    }

    @Test
    void rejectionAmongConfirmationsStillDemotesAutoExecute() {
        recordDecisions(3, ConfirmationDecision.CONFIRMED);
        recordDecisions(1, ConfirmationDecision.REJECTED);
        recordDecisions(2, ConfirmationDecision.CONFIRMED);

        assertEquals(CONFIRM, adjuster.adjust(AUTO_EXECUTE, new BandAdjustmentContext(PRINCIPAL, INTENT, NS)));
    }

    @Test
    void enoughConsecutiveConfirmationsAfterRejectionRestoredAutoExecute() {
        recordDecisions(1, ConfirmationDecision.REJECTED);
        recordDecisions(5, ConfirmationDecision.CONFIRMED);

        assertEquals(AUTO_EXECUTE, adjuster.adjust(AUTO_EXECUTE, new BandAdjustmentContext(PRINCIPAL, INTENT, NS)));
    }

    @Test
    void threeRejectionsEscalateRegardlessOfBaseBand() {
        recordDecisions(3, ConfirmationDecision.REJECTED);

        assertEquals(ESCALATE, adjuster.adjust(AUTO_EXECUTE, new BandAdjustmentContext(PRINCIPAL, INTENT, NS)));
        assertEquals(ESCALATE, adjuster.adjust(CONFIRM, new BandAdjustmentContext(PRINCIPAL, INTENT, NS)));
    }

    @Test
    void escalationFromMixedHistory() {
        recordDecisions(2, ConfirmationDecision.CONFIRMED);
        recordDecisions(1, ConfirmationDecision.REJECTED);
        recordDecisions(1, ConfirmationDecision.CONFIRMED);
        recordDecisions(1, ConfirmationDecision.REJECTED);
        recordDecisions(1, ConfirmationDecision.REJECTED);

        assertEquals(ESCALATE, adjuster.adjust(CONFIRM, new BandAdjustmentContext(PRINCIPAL, INTENT, NS)));
    }

    @Test
    void escalateBaseBandStaysEscalateEvenWithConfirmations() {
        recordDecisions(5, ConfirmationDecision.CONFIRMED);

        assertEquals(ESCALATE, adjuster.adjust(ESCALATE, new BandAdjustmentContext(PRINCIPAL, INTENT, NS)));
    }

    @Test
    void perNamespaceConfigRespected() {
        var strictConfig = new BandAdjustmentConfig(10, 2);
        var adjusterStrict = new ConfirmationBasedBandAdjuster(
                store, ns -> "high-risk".equals(ns) ? strictConfig : BandAdjustmentConfig.DEFAULT);

        for (int i = 0; i < 5; i++) {
            store.record(new ConfirmationRecord(PRINCIPAL, INTENT, "high-risk",
                    ConfirmationDecision.CONFIRMED, Instant.now()));
        }

        assertEquals(CONFIRM, adjusterStrict.adjust(CONFIRM, new BandAdjustmentContext(PRINCIPAL, INTENT, "high-risk")));

        for (int i = 0; i < 5; i++) {
            store.record(new ConfirmationRecord(PRINCIPAL, INTENT, "high-risk",
                    ConfirmationDecision.CONFIRMED, Instant.now()));
        }

        assertEquals(AUTO_EXECUTE, adjusterStrict.adjust(CONFIRM, new BandAdjustmentContext(PRINCIPAL, INTENT, "high-risk")));
    }

    @Test
    void lowerEscalationThresholdTriggersEarlier() {
        var strictConfig = new BandAdjustmentConfig(5, 2);
        var adjusterStrict = new ConfirmationBasedBandAdjuster(store, ns -> strictConfig);

        recordDecisions(2, ConfirmationDecision.REJECTED);

        assertEquals(ESCALATE, adjusterStrict.adjust(CONFIRM, new BandAdjustmentContext(PRINCIPAL, INTENT, NS)));
    }

    @Test
    void differentPrincipalsAreIndependent() {
        recordDecisions(5, ConfirmationDecision.CONFIRMED);

        assertEquals(AUTO_EXECUTE, adjuster.adjust(CONFIRM, new BandAdjustmentContext(PRINCIPAL, INTENT, NS)));
        assertEquals(CONFIRM, adjuster.adjust(CONFIRM, new BandAdjustmentContext("user-2", INTENT, NS)));
    }

    @Test
    void differentIntentsAreIndependent() {
        recordDecisions(5, ConfirmationDecision.CONFIRMED);

        assertEquals(AUTO_EXECUTE, adjuster.adjust(CONFIRM, new BandAdjustmentContext(PRINCIPAL, INTENT, NS)));
        assertEquals(CONFIRM, adjuster.adjust(CONFIRM, new BandAdjustmentContext(PRINCIPAL, "other-intent", NS)));
    }

    @Test
    void inactiveAutoExecuteDecaysToConfirm() {
        var now           = Instant.parse("2026-12-13T00:00:00Z");
        var clock         = java.time.Clock.fixed(now, java.time.ZoneOffset.UTC);
        var decayAdjuster = new ConfirmationBasedBandAdjuster(store, ns -> BandAdjustmentConfig.DEFAULT, clock);

        store.record(new ConfirmationRecord(PRINCIPAL, INTENT, NS,
                                            ConfirmationDecision.CONFIRMED, now.minus(java.time.Duration.ofDays(31))));

        assertEquals(CONFIRM, decayAdjuster.adjust(AUTO_EXECUTE, new BandAdjustmentContext(PRINCIPAL, INTENT, NS)));
    }

    @Test
    void recentActivityPreventsDecay() {
        var now           = Instant.parse("2026-12-13T00:00:00Z");
        var clock         = java.time.Clock.fixed(now, java.time.ZoneOffset.UTC);
        var decayAdjuster = new ConfirmationBasedBandAdjuster(store, ns -> BandAdjustmentConfig.DEFAULT, clock);

        store.record(new ConfirmationRecord(PRINCIPAL, INTENT, NS,
                                            ConfirmationDecision.CONFIRMED, now.minus(java.time.Duration.ofDays(29))));

        assertEquals(AUTO_EXECUTE, decayAdjuster.adjust(AUTO_EXECUTE, new BandAdjustmentContext(PRINCIPAL, INTENT, NS)));
    }

    @Test
    void confirmDoesNotDecayToEscalate() {
        var now           = Instant.parse("2026-12-13T00:00:00Z");
        var clock         = java.time.Clock.fixed(now, java.time.ZoneOffset.UTC);
        var decayAdjuster = new ConfirmationBasedBandAdjuster(store, ns -> BandAdjustmentConfig.DEFAULT, clock);

        store.record(new ConfirmationRecord(PRINCIPAL, INTENT, NS,
                                            ConfirmationDecision.CONFIRMED, now.minus(java.time.Duration.ofDays(60))));

        assertEquals(CONFIRM, decayAdjuster.adjust(CONFIRM, new BandAdjustmentContext(PRINCIPAL, INTENT, NS)));
    }

    @Test
    void zeroInactivityDaysDisablesDecay() {
        var now           = Instant.parse("2026-12-13T00:00:00Z");
        var clock         = java.time.Clock.fixed(now, java.time.ZoneOffset.UTC);
        var noDecayConfig = new BandAdjustmentConfig(5, 3, 0);
        var decayAdjuster = new ConfirmationBasedBandAdjuster(store, ns -> noDecayConfig, clock);

        store.record(new ConfirmationRecord(PRINCIPAL, INTENT, NS,
                                            ConfirmationDecision.CONFIRMED, now.minus(java.time.Duration.ofDays(365))));

        assertEquals(AUTO_EXECUTE, decayAdjuster.adjust(AUTO_EXECUTE, new BandAdjustmentContext(PRINCIPAL, INTENT, NS)));
    }


    private void recordDecisions(int count, ConfirmationDecision decision) {
        for (int i = 0; i < count; i++) {
            store.record(new ConfirmationRecord(
                    PRINCIPAL, INTENT, NS, decision, Instant.now()));
        }
    }
}
