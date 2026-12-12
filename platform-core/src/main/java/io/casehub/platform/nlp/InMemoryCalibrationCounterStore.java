package io.casehub.platform.nlp;

import io.casehub.platform.api.nlp.CalibrationCounterStore;
import io.casehub.platform.api.nlp.CalibrationCounters;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

public class InMemoryCalibrationCounterStore implements CalibrationCounterStore {

    private final ConcurrentHashMap<String, CalibrationCounters> store = new ConcurrentHashMap<>();

    @Override
    public void save(String namespace, CalibrationCounters counters) {
        store.put(namespace, counters);
    }

    @Override
    public Optional<CalibrationCounters> load(String namespace) {
        return Optional.ofNullable(store.get(namespace));
    }

    @Override
    public Map<String, CalibrationCounters> loadAll() {
        return Map.copyOf(store);
    }
}
