package io.casehub.platform.api.nlp;

import java.util.Map;
import java.util.Optional;
import java.util.function.UnaryOperator;

public interface CalibrationCounterStore {

    void save(String namespace, CalibrationCounters counters);

    Optional<CalibrationCounters> load(String namespace);

    Map<String, CalibrationCounters> loadAll();

    default void compute(String namespace, UnaryOperator<CalibrationCounters> updater) {
        CalibrationCounters current = load(namespace).orElse(CalibrationCounters.empty());
        save(namespace, updater.apply(current));
    }
}
