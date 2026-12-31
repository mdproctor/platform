package io.casehub.plugin.catalog.core;

import io.casehub.plugin.manifest.PlaybookStore;
import io.casehub.plugin.manifest.PluginIdentity;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

class InMemoryPlaybookStoreTest extends PlaybookStoreContractTest {

    @Override
    protected PlaybookStore createStore() {
        return new InMemoryPlaybookStore();
    }

    @Test
    void concurrent_store_load() throws Exception {
        var store = new InMemoryPlaybookStore();
        var executor = Executors.newFixedThreadPool(8);
        var latch = new CountDownLatch(1);
        var futures = IntStream.range(0, 100).mapToObj(i -> executor.submit(() -> {
            latch.await();
            var id = new PluginIdentity("p" + i, "1", null);
            store.store(id, "content-" + i);
            assertThat(store.load(id)).isPresent();
            return null;
        })).toList();
        latch.countDown();
        for (var f : futures) f.get(5, TimeUnit.SECONDS);
        executor.shutdown();
        assertThat(store.list()).hasSize(100);
    }
}
