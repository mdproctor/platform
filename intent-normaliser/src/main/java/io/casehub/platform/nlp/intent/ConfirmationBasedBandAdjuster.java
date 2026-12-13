package io.casehub.platform.nlp.intent;

import io.casehub.platform.api.nlp.BandAdjustmentContext;
import io.casehub.platform.api.nlp.BandAdjuster;
import io.casehub.platform.api.nlp.BandAdjustmentConfig;
import io.casehub.platform.api.nlp.ConfidenceScore.ConfidenceBand;
import io.casehub.platform.api.nlp.ConfirmationDecision;
import io.casehub.platform.api.nlp.ConfirmationHistoryStore;
import io.casehub.platform.api.nlp.ConfirmationRecord;

import java.util.List;
import java.util.Objects;
import java.util.function.Function;

public class ConfirmationBasedBandAdjuster implements BandAdjuster {

    private final ConfirmationHistoryStore historyStore;
    private final Function<String, BandAdjustmentConfig> configByNamespace;
    private final java.time.Clock                        clock;


    public ConfirmationBasedBandAdjuster(ConfirmationHistoryStore historyStore,
                                         Function<String, BandAdjustmentConfig> configByNamespace) {
        this(historyStore, configByNamespace, java.time.Clock.systemUTC());
    }

    public ConfirmationBasedBandAdjuster(ConfirmationHistoryStore historyStore,
                                         Function<String, BandAdjustmentConfig> configByNamespace,
                                         java.time.Clock clock) {
        this.historyStore      = Objects.requireNonNull(historyStore, "historyStore");
        this.configByNamespace = Objects.requireNonNull(configByNamespace, "configByNamespace");
        this.clock             = Objects.requireNonNull(clock, "clock");
    }


    @Override
    public ConfidenceBand adjust(ConfidenceBand baseBand, BandAdjustmentContext context) {
        var config     = configByNamespace.apply(context.namespace());
        int windowSize = Math.max(config.promotionThreshold(), config.escalationThreshold());
        List<ConfirmationRecord> decisions = historyStore.lastDecisions(
                context.principalId(), context.intentName(), context.namespace(), windowSize);

        if (decisions.isEmpty()) {return baseBand;}

        ConfirmationRecord mostRecent = decisions.getLast();
        if (config.inactivityDays() > 0) {
            java.time.Instant cutoff = clock.instant().minus(
                    java.time.Duration.ofDays(config.inactivityDays()));
            if (mostRecent.timestamp().isBefore(cutoff)
                && baseBand == ConfidenceBand.AUTO_EXECUTE) {
                return ConfidenceBand.CONFIRM;
            }
        }

        long totalRejections = decisions.stream()
                                        .filter(d -> d.decision() == ConfirmationDecision.REJECTED)
                                        .count();

        if (totalRejections >= config.escalationThreshold()) {
            return ConfidenceBand.ESCALATE;
        }

        int consecutiveConfirmations = countConsecutiveConfirmationsFromEnd(decisions);

        if (consecutiveConfirmations >= config.promotionThreshold()) {
            return baseBand.ordinal() <= ConfidenceBand.CONFIRM.ordinal()
                   ? ConfidenceBand.AUTO_EXECUTE : baseBand;
        }

        if (totalRejections > 0 && baseBand == ConfidenceBand.AUTO_EXECUTE) {
            return ConfidenceBand.CONFIRM;
        }

        return baseBand;
    }

    private static int countConsecutiveConfirmationsFromEnd(List<ConfirmationRecord> decisions) {
        int count = 0;
        for (int i = decisions.size() - 1; i >= 0; i--) {
            if (decisions.get(i).decision() == ConfirmationDecision.CONFIRMED) {
                count++;
            } else {
                break;
            }
        }
        return count;
    }
}
