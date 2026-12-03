package io.casehub.rule.language.api;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class StatementKindTest {
    @Test
    void threeValues() {
        assertEquals(3, StatementKind.values().length);
        assertNotNull(StatementKind.CONDITION);
        assertNotNull(StatementKind.FACT);
        assertNotNull(StatementKind.NAME_TYPE);
    }
}
