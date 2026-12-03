package io.casehub.rule.language.api.tree;

import io.casehub.rule.language.api.TypeId;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ClauseNameTypeTest {
    @Test
    void nameTypeCarriesNameAndType() {
        var type = new TypeId("billing", "Company");
        var nt = new Clause.NameType("Globex", type);
        assertEquals("Globex", nt.name());
        assertEquals(type, nt.type());
    }

    @Test
    void nameTypeIsAClause() {
        var nt = new Clause.NameType("Acme", new TypeId("billing", "Company"));
        assertInstanceOf(Clause.class, nt);
    }

    @Test
    void rejectsNullName() {
        assertThrows(NullPointerException.class,
                () -> new Clause.NameType(null, new TypeId("ns", "T")));
    }

    @Test
    void rejectsNullType() {
        assertThrows(NullPointerException.class,
                () -> new Clause.NameType("Test", null));
    }
}
