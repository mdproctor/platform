package io.casehub.platform.api.nlp;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ResolutionTraceTest {

    @Test
    void constructsWithRequiredFields() {
        var trace = new ResolutionTrace("check-balance", "banking",
                Map.of("accountId", "123"), "Balance: $4,230");
        assertEquals("check-balance", trace.action());
        assertEquals("banking", trace.namespace());
        assertEquals("123", trace.fields().get("accountId"));
        assertEquals("Balance: $4,230", trace.outcome());
    }

    @Test
    void nullFieldsDefaultToEmptyMap() {
        var trace = new ResolutionTrace("action", "ns", null, null);
        assertEquals(Map.of(), trace.fields());
    }

    @Test
    void fieldsAreDefensivelyCopied() {
        var mutable = new HashMap<String, String>();
        mutable.put("key", "value");
        var trace = new ResolutionTrace("action", "ns", mutable, null);
        assertThrows(UnsupportedOperationException.class, () -> trace.fields().put("x", "y"));
    }

    @Test
    void nullActionThrows() {
        assertThrows(NullPointerException.class,
                () -> new ResolutionTrace(null, "ns", Map.of(), null));
    }

    @Test
    void nullNamespaceThrows() {
        assertThrows(NullPointerException.class,
                () -> new ResolutionTrace("action", null, Map.of(), null));
    }
}
