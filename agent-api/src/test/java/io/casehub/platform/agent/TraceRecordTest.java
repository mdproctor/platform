package io.casehub.platform.agent;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TraceRecordTest {

    @Test
    void compactForm() {
        var trace = new TraceRecord("check-balance", "household:finance",
                Map.of("accountId", "123"), "{balance: 4230}");
        assertEquals("[reflex: check-balance → {balance: 4230}]", trace.toCompactForm());
    }

    @Test
    void nullParametersDefaultToEmpty() {
        var trace = new TraceRecord("check-balance", "household:finance",
                null, "ok");
        assertTrue(trace.parameters().isEmpty());
    }

    @Test
    void rejectsNullIntentName() {
        assertThrows(NullPointerException.class,
                () -> new TraceRecord(null, "ns", Map.of(), "ok"));
    }

    @Test
    void rejectsNullNamespace() {
        assertThrows(NullPointerException.class,
                () -> new TraceRecord("intent", null, Map.of(), "ok"));
    }

    @Test
    void parametersAreDefensivelyCopied() {
        var mutable = new java.util.HashMap<String, String>();
        mutable.put("a", "b");
        var trace = new TraceRecord("intent", "ns", mutable, "ok");
        mutable.put("c", "d");
        assertEquals(1, trace.parameters().size());
    }
}
