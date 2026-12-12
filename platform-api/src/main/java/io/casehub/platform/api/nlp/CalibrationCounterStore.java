package io.casehub.platform.api.nlp;

import java.util.Map;
import java.util.Optional;

public interface CalibrationCounterStore {

    void save(String namespace, CalibrationCounters counters);

    Optional<CalibrationCounters> load(String namespace);

    Map<String, CalibrationCounters> loadAll();
}
