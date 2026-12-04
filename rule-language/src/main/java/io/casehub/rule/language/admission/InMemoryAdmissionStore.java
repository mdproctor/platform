package io.casehub.rule.language.admission;

import io.casehub.rule.language.api.AdmissionStore;
import io.casehub.rule.language.api.ExactStatementEntry;

import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

public final class InMemoryAdmissionStore implements AdmissionStore {

    private record StoreKey(String canonicalKey, String tenant, String namespace) {}

    private final ConcurrentHashMap<StoreKey, ExactStatementEntry> store = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<StoreKey, Boolean> invalidated = new ConcurrentHashMap<>();

    @Override
    public Optional<ExactStatementEntry> lookup(String canonicalKey, String tenant, String namespace) {
        var key = new StoreKey(canonicalKey, tenant, namespace);
        if (invalidated.containsKey(key)) return Optional.empty();
        return Optional.ofNullable(store.get(key));
    }

    @Override
    public void admit(ExactStatementEntry entry, String tenant, String namespace) {
        var key = new StoreKey(entry.canonicalKey(), tenant, namespace);
        var existing = store.get(key);
        if (invalidated.containsKey(key) && existing != null
                && existing.tree().equals(entry.tree())) {
            return;
        }
        invalidated.remove(key);
        store.put(key, entry);
    }

    @Override
    public void invalidate(String canonicalKey, String tenant, String namespace) {
        invalidated.put(new StoreKey(canonicalKey, tenant, namespace), Boolean.TRUE);
    }

    @Override
    public void remove(String canonicalKey, String tenant, String namespace) {
        var key = new StoreKey(canonicalKey, tenant, namespace);
        store.remove(key);
        invalidated.remove(key);
    }

    public int size() { return store.size(); }
}
