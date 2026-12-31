package io.casehub.plugin.catalog.core;

import io.casehub.plugin.manifest.PluginIdentity;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

class NoOpPlaybookStoreTest {

    private final NoOpPlaybookStore store = new NoOpPlaybookStore();
    private final PluginIdentity id = new PluginIdentity("p", "1", null);

    @Test
    void store_discards() {
        store.store(id, "content");
        assertThat(store.load(id)).isEmpty();
    }

    @Test
    void list_always_empty() {
        store.store(id, "content");
        assertThat(store.list()).isEmpty();
    }

    @Test
    void remove_silent() {
        assertThatCode(() -> store.remove(id)).doesNotThrowAnyException();
    }
}
