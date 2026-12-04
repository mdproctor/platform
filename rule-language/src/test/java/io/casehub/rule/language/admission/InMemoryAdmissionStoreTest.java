package io.casehub.rule.language.admission;

import io.casehub.rule.language.api.ExactStatementEntry;
import io.casehub.rule.language.api.StatementKind;
import io.casehub.rule.language.api.TypeId;
import io.casehub.rule.language.api.tree.*;
import io.casehub.rule.language.api.MemberId;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class InMemoryAdmissionStoreTest {

    private final Clause sampleTree = new Clause.Compare(
            new Value.Prop(new Thing.Bound(new BindingId(0)),
                    new MemberId(new TypeId("billing", "Invoice"), "total")),
            Op.GT,
            new Value.Literal(10000, "$10,000", null));

    private ExactStatementEntry entry(String key) {
        return new ExactStatementEntry(key, sampleTree, StatementKind.CONDITION, List.of(), "v1");
    }

    @Test
    void admitAndLookup() {
        var store = new InMemoryAdmissionStore();
        store.admit(entry("the total is over $10,000"), "tenant1", "default");
        var result = store.lookup("the total is over $10,000", "tenant1", "default");
        assertTrue(result.isPresent());
        assertEquals("the total is over $10,000", result.get().canonicalKey());
    }

    @Test
    void lookupMiss() {
        var store = new InMemoryAdmissionStore();
        var result = store.lookup("nonexistent", "tenant1", "default");
        assertFalse(result.isPresent());
    }

    @Test
    void invalidatePreventsLookup() {
        var store = new InMemoryAdmissionStore();
        store.admit(entry("key1"), "t", "ns");
        store.invalidate("key1", "t", "ns");
        assertFalse(store.lookup("key1", "t", "ns").isPresent());
    }

    @Test
    void removeDeletesEntry() {
        var store = new InMemoryAdmissionStore();
        store.admit(entry("key1"), "t", "ns");
        store.remove("key1", "t", "ns");
        assertFalse(store.lookup("key1", "t", "ns").isPresent());
    }

    @Test
    void reAdmitSameTreeAfterInvalidateIsNoOp() {
        var store = new InMemoryAdmissionStore();
        store.admit(entry("key1"), "t", "ns");
        store.invalidate("key1", "t", "ns");
        store.admit(entry("key1"), "t", "ns");
        assertFalse(store.lookup("key1", "t", "ns").isPresent(),
                "Re-admission with same tree after invalidation is no-op (anti-cycling)");
    }

    @Test
    void admitDifferentTreeAfterInvalidateSucceeds() {
        var store = new InMemoryAdmissionStore();
        store.admit(entry("key1"), "t", "ns");
        store.invalidate("key1", "t", "ns");
        var differentTree = new Clause.Compare(
                new Value.Prop(new Thing.Bound(new BindingId(0)),
                        new MemberId(new TypeId("billing", "Invoice"), "total")),
                Op.GE,
                new Value.Literal(10000, "$10,000", null));
        var newEntry = new ExactStatementEntry("key1", differentTree,
                StatementKind.CONDITION, List.of(), "v1");
        store.admit(newEntry, "t", "ns");
        assertTrue(store.lookup("key1", "t", "ns").isPresent(),
                "Re-admission with different tree should succeed");
    }

    @Test
    void tenantAndNamespaceScoping() {
        var store = new InMemoryAdmissionStore();
        store.admit(entry("key1"), "tenant1", "ns1");
        assertFalse(store.lookup("key1", "tenant2", "ns1").isPresent());
        assertFalse(store.lookup("key1", "tenant1", "ns2").isPresent());
        assertTrue(store.lookup("key1", "tenant1", "ns1").isPresent());
    }
}
