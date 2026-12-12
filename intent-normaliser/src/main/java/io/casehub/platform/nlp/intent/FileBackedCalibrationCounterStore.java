package io.casehub.platform.nlp.intent;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import io.casehub.platform.api.nlp.CalibrationCounterStore;
import io.casehub.platform.api.nlp.CalibrationCounters;
import jakarta.annotation.Priority;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Alternative;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.logging.Logger;

@Alternative
@Priority(100)
@ApplicationScoped
public class FileBackedCalibrationCounterStore implements CalibrationCounterStore {

    private static final Logger LOG = Logger.getLogger(FileBackedCalibrationCounterStore.class.getName());
    private static final ObjectMapper YAML = new ObjectMapper(new YAMLFactory());
    private static final TypeReference<Map<String, CounterRecord>> TYPE_REF = new TypeReference<>() {};

    private final Path filePath;
    private final ConcurrentHashMap<String, CalibrationCounters> cache = new ConcurrentHashMap<>();
    private volatile boolean loaded;

    @Inject
    public FileBackedCalibrationCounterStore(
            @ConfigProperty(name = "casehub.calibration.store.path",
                            defaultValue = "data/calibration-counters.yaml") String path) {
        this.filePath = Path.of(path);
    }

    @Override
    public synchronized void save(String namespace, CalibrationCounters counters) {
        ensureLoaded();
        cache.put(namespace, counters);
        flush();
    }

    @Override
    public synchronized void compute(String namespace,
                                      java.util.function.UnaryOperator<CalibrationCounters> updater) {
        ensureLoaded();
        CalibrationCounters current = cache.getOrDefault(namespace, CalibrationCounters.empty());
        cache.put(namespace, updater.apply(current));
        flush();
    }

    @Override
    public Optional<CalibrationCounters> load(String namespace) {
        ensureLoaded();
        return Optional.ofNullable(cache.get(namespace));
    }

    @Override
    public Map<String, CalibrationCounters> loadAll() {
        ensureLoaded();
        return Map.copyOf(cache);
    }

    private void ensureLoaded() {
        if (loaded) return;
        synchronized (this) {
            if (loaded) return;
            if (Files.exists(filePath)) {
                try {
                    Map<String, CounterRecord> raw = YAML.readValue(filePath.toFile(), TYPE_REF);
                    raw.forEach((ns, r) -> cache.put(ns, r.toCounters()));
                } catch (IOException e) {
                    LOG.log(Level.WARNING, "Failed to read calibration counters from " + filePath, e);
                }
            }
            loaded = true;
        }
    }

    private void flush() {
        try {
            Path parent = filePath.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Map<String, CounterRecord> raw = new LinkedHashMap<>();
            cache.forEach((ns, c) -> raw.put(ns, CounterRecord.from(c)));
            YAML.writeValue(filePath.toFile(), raw);
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to write calibration counters to " + filePath, e);
        }
    }

    record CounterRecord(long autoCorrect, long autoIncorrect,
                          long confirmCorrect, long confirmIncorrect) {

        CalibrationCounters toCounters() {
            return new CalibrationCounters(autoCorrect, autoIncorrect, confirmCorrect, confirmIncorrect);
        }

        static CounterRecord from(CalibrationCounters c) {
            return new CounterRecord(c.autoCorrect(), c.autoIncorrect(),
                    c.confirmCorrect(), c.confirmIncorrect());
        }
    }
}
