package io.casehub.platform.api.nlp;

import io.casehub.platform.api.nlp.ConfidenceScore.ConfidenceBand;

@FunctionalInterface
public interface BandAdjuster {

    ConfidenceBand adjust(ConfidenceBand baseBand, BandAdjustmentContext context);

    static BandAdjuster identity() {
        return (band, ctx) -> band;
    }

    default BandAdjuster andThen(BandAdjuster after) {
        return (band, ctx) -> after.adjust(this.adjust(band, ctx), ctx);
    }
}
