package io.casehub.platform.nlp;

import io.casehub.platform.api.nlp.CalibrationState;
import io.casehub.platform.api.nlp.CalibrationStore;
import io.casehub.platform.api.nlp.ConfidenceScore.ConfidenceBand;

public class NoOpCalibrationStore implements CalibrationStore {

    @Override
    public void recordOutcome(String namespace, ConfidenceBand band, boolean correct) {}

    @Override
    public CalibrationState current(String namespace) {
        return CalibrationState.defaults();
    }
}
