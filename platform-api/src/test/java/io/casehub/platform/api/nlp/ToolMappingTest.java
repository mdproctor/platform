package io.casehub.platform.api.nlp;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ToolMappingTest {

    @Test
    void mapFields_renamesKeys() {
        var mapping = new ToolMapping("pay-bill", "household:finance",
                "make_payment", Map.of("billType", "type"));
        var result = mapping.mapFields(Map.of("billType", "electricity", "amount", "50"));
        assertEquals("electricity", result.get("type"));
        assertEquals("50", result.get("amount"));
    }

    @Test
    void mapFields_emptyMappingsPassThrough() {
        var mapping = new ToolMapping("check-balance", "household:finance",
                "get_balance", Map.of());
        var input = Map.of("accountId", "123");
        assertEquals(input, mapping.mapFields(input));
    }

    @Test
    void nullFieldMappingsDefaultToEmpty() {
        var mapping = new ToolMapping("check-balance", "household:finance",
                "get_balance", null);
        assertNotNull(mapping.fieldMappings());
        assertTrue(mapping.fieldMappings().isEmpty());
    }

    @Test
    void rejectsNullIntentName() {
        assertThrows(NullPointerException.class,
                () -> new ToolMapping(null, "ns", "tool", Map.of()));
    }

    @Test
    void rejectsNullNamespace() {
        assertThrows(NullPointerException.class,
                () -> new ToolMapping("intent", null, "tool", Map.of()));
    }

    @Test
    void rejectsNullToolName() {
        assertThrows(NullPointerException.class,
                () -> new ToolMapping("intent", "ns", null, Map.of()));
    }

    @Test
    void fieldMappingsAreDefensivelyCopied() {
        var mutable = new java.util.HashMap<String, String>();
        mutable.put("a", "b");
        var mapping = new ToolMapping("intent", "ns", "tool", mutable);
        mutable.put("c", "d");
        assertEquals(1, mapping.fieldMappings().size());
    }
}
