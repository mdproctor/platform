package io.casehub.platform.nlp.intent;

import io.casehub.platform.api.nlp.CalibrationCounterStore;
import io.casehub.platform.api.nlp.CalibrationCounters;
import io.casehub.platform.api.nlp.CalibrationState;
import io.casehub.platform.api.nlp.CalibrationStore;
import io.casehub.platform.api.nlp.ConfidenceScore.ConfidenceBand;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import java.util.Objects;

@ApplicationScoped
public class AdaptiveCalibrationStore implements CalibrationStore {

    private static final double DEFAULT_AUTO = 0.95;
    private static final double DEFAULT_CONFIRM = 0.80;
    private static final double IMPLIED_AUTO_PRECISION = 0.95;
    private static final double IMPLIED_CONFIRM_PRECISION = 0.80;
    private static final int MIN_SAMPLES = 10;
    private static final double ADJUSTMENT_STEP = 0.02;
    private static final double MAX_THRESHOLD = 0.99;

    private final CalibrationCounterStore counterStore;

    @Inject
    public AdaptiveCalibrationStore(CalibrationCounterStore counterStore) {
        this.counterStore = Objects.requireNonNull(counterStore, "counterStore");
    }

    @Override
    public void recordOutcome(String namespace, ConfidenceBand band, boolean correct) {
        Objects.requireNonNull(namespace, "namespace");
        Objects.requireNonNull(band, "band");

        if (band == ConfidenceBand.ESCALATE) {
            return;
        }

        CalibrationCounters current = counterStore.load(namespace)
                .orElse(CalibrationCounters.empty());

        CalibrationCounters updated = increment(current, band, correct);
        counterStore.save(namespace, updated);
    }

    @Override
    public CalibrationState current(String namespace) {
        Objects.requireNonNull(namespace, "namespace");

        CalibrationCounters counters = counterStore.load(namespace)
                .orElse(null);
        if (counters == null) {
            return CalibrationState.defaults();
        }

        double autoThreshold = adjustThreshold(
                DEFAULT_AUTO, IMPLIED_AUTO_PRECISION,
                counters.autoCorrect(), counters.autoIncorrect());

        double confirmThreshold = adjustThreshold(
                DEFAULT_CONFIRM, IMPLIED_CONFIRM_PRECISION,
                counters.confirmCorrect(), counters.confirmIncorrect());

        if (autoThreshold < confirmThreshold) {
            autoThreshold = confirmThreshold;
        }

        return new CalibrationState(autoThreshold, confirmThreshold);
    }

    private static CalibrationCounters increment(CalibrationCounters c,
                                                  ConfidenceBand band, boolean correct) {
        long ac = c.autoCorrect();
        long ai = c.autoIncorrect();
        long cc = c.confirmCorrect();
        long ci = c.confirmIncorrect();

        if (band == ConfidenceBand.AUTO_EXECUTE) {
            if (correct) ac++; else ai++;
        } else {
            if (correct) cc++; else ci++;
        }

        return new CalibrationCounters(ac, ai, cc, ci);
    }

    static double adjustThreshold(double defaultThreshold, double impliedPrecision,
                                  long correct, long incorrect) {
        long total = correct + incorrect;
        if (total < MIN_SAMPLES) {
            return defaultThreshold;
        }

        double observedPrecision = (double) correct / total;
        if (observedPrecision >= impliedPrecision) {
            return defaultThreshold;
        }

        double gap = impliedPrecision - observedPrecision;
        double steps = Math.ceil(gap / ADJUSTMENT_STEP);
        double adjusted = defaultThreshold + steps * ADJUSTMENT_STEP;
        return Math.min(adjusted, MAX_THRESHOLD);
    }
}
