package io.casehub.platform.nlp;

import io.casehub.platform.api.nlp.BandAdjustmentContext;
import io.casehub.platform.api.nlp.BandAdjuster;
import io.casehub.platform.api.nlp.ConfidenceScore.ConfidenceBand;

public class NoOpBandAdjuster implements BandAdjuster {

    @Override
    public ConfidenceBand adjust(ConfidenceBand baseBand, BandAdjustmentContext context) {
        return baseBand;
    }
}
