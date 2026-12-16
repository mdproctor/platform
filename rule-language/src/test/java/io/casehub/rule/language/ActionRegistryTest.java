package io.casehub.rule.language;

import io.casehub.rule.language.api.*;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ActionRegistryTest {

    static final TypeId CUSTOMER_TYPE = new TypeId("billing", "Customer");

    @Test
    void action_registered_and_resolved() {
        var registry = new ActionRegistry();
        registry.register(new ActionForm(
                new ActionId("escalate-to-collections"),
                "escalate <Customer> to collections",
                Map.of("target", CUSTOMER_TYPE)));

        var scope = CheckScope.singleSubject(CUSTOMER_TYPE);
        var result = registry.resolve("escalate the customer to collections", scope);
        assertNotNull(result);
        assertEquals(new ActionId("escalate-to-collections"), result.id());
    }

    @Test
    void unregistered_action_returns_null() {
        var registry = new ActionRegistry();
        var scope = CheckScope.singleSubject(CUSTOMER_TYPE);
        var result = registry.resolve("unknown action text", scope);
        assertNull(result);
    }

    @Test
    void multiple_actions_resolved_by_pattern() {
        var registry = new ActionRegistry();
        registry.register(new ActionForm(
                new ActionId("escalate"),
                "escalate <Customer> to collections",
                Map.of("target", CUSTOMER_TYPE)));
        registry.register(new ActionForm(
                new ActionId("flag"),
                "flag <Customer>",
                Map.of("target", CUSTOMER_TYPE)));

        var scope = CheckScope.singleSubject(CUSTOMER_TYPE);

        var r1 = registry.resolve("escalate the customer to collections", scope);
        assertNotNull(r1);
        assertEquals(new ActionId("escalate"), r1.id());

        var r2 = registry.resolve("flag the customer", scope);
        assertNotNull(r2);
        assertEquals(new ActionId("flag"), r2.id());
    }

    @Test
    void action_args_contain_thing_ref() {
        var registry = new ActionRegistry();
        registry.register(new ActionForm(
                new ActionId("notify"),
                "notify <Customer>",
                Map.of("target", CUSTOMER_TYPE)));

        var scope = CheckScope.singleSubject(CUSTOMER_TYPE);
        var result = registry.resolve("notify the customer", scope);
        assertNotNull(result);
        assertFalse(result.args().isEmpty());
    }
}
