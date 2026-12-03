package io.casehub.rule.language.api.tree;

import io.casehub.rule.language.api.TypeId;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ThingNamedTest {
    @Test
    void namedThingCarriesNameAndType() {
        var type = new TypeId("billing", "Customer");
        var named = new Thing.Named("Globex", type);
        assertEquals("Globex", named.name());
        assertEquals(type, named.type());
    }

    @Test
    void namedThingIsAThing() {
        var named = new Thing.Named("Acme", new TypeId("billing", "Company"));
        assertInstanceOf(Thing.class, named);
    }

    @Test
    void exhaustiveSwitchCoversNamed() {
        Thing thing = new Thing.Named("Test", new TypeId("ns", "T"));
        String result = switch (thing) {
            case Thing.Bound b -> "bound";
            case Thing.Nav n -> "nav";
            case Thing.Select s -> "select";
            case Thing.Named n -> "named:" + n.name();
        };
        assertEquals("named:Test", result);
    }

    @Test
    void rejectsNullName() {
        assertThrows(NullPointerException.class,
                () -> new Thing.Named(null, new TypeId("ns", "T")));
    }

    @Test
    void rejectsNullType() {
        assertThrows(NullPointerException.class,
                () -> new Thing.Named("Test", null));
    }
}
