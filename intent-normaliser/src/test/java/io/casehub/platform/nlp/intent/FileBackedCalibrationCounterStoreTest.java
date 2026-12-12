package io.casehub.platform.nlp.intent;

import io.casehub.platform.api.nlp.CalibrationCounters;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class FileBackedCalibrationCounterStoreTest {

    @TempDir
    Path tempDir;

    @Test
    void saveAndLoadRoundTrips() {
        var store = newStore();
        var counters = new CalibrationCounters(10, 2, 8, 1);

        store.save("banking", counters);

        assertThat(store.load("banking")).contains(counters);
    }

    @Test
    void loadReturnsEmptyForUnknownNamespace() {
        var store = newStore();

        assertThat(store.load("unknown")).isEmpty();
    }

    @Test
    void loadAllReturnsAllNamespaces() {
        var store = newStore();
        store.save("banking", new CalibrationCounters(10, 2, 8, 1));
        store.save("retail", new CalibrationCounters(5, 0, 3, 0));

        var all = store.loadAll();
        assertThat(all).hasSize(2);
        assertThat(all).containsKey("banking");
        assertThat(all).containsKey("retail");
    }

    @Test
    void survivesFreshInstance() {
        var path = tempDir.resolve("counters.yaml").toString();
        var original = new CalibrationCounters(20, 5, 15, 3);

        var store1 = new FileBackedCalibrationCounterStore(path);
        store1.save("banking", original);

        var store2 = new FileBackedCalibrationCounterStore(path);
        assertThat(store2.load("banking")).contains(original);
    }

    @Test
    void loadAllEmptyWhenNoFile() {
        var store = newStore();
        assertThat(store.loadAll()).isEmpty();
    }

    private FileBackedCalibrationCounterStore newStore() {
        return new FileBackedCalibrationCounterStore(
                tempDir.resolve("counters.yaml").toString());
    }
}
