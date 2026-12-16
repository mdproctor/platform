package io.casehub.rule.language.api.tree;

import io.casehub.rule.language.api.*;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class RuleTreeTypesTest {

    @Test
    void escalate_rule_tree_construction() {
        var b0 = new BindingId(0);
        var b1 = new BindingId(1);
        var customerType = new TypeId("billing", "Customer");
        var invoiceType = new TypeId("billing", "Invoice");
        var invoicesRel = new RelationId(customerType, "invoices");
        var paymentsRel = new RelationId(customerType, "payments");
        var overdueValue = new EnumValueId(
                new MemberId(invoiceType, "status"), "OVERDUE");

        var intro0 = new Introduction(b0, customerType, null,
                new Introduction.Origin.Free(Filter.NONE));
        var intro1 = new Introduction(b1, invoiceType, null,
                new Introduction.Origin.Related(b0, invoicesRel,
                        new Filter(List.of(overdueValue))));

        var totalMember = new MemberId(invoiceType, "total");
        var anyOfGroup = new ConditionGroup(GroupKind.Any.INSTANCE, List.of(
                new ConditionItem.Line(new Clause.Compare(
                        new Value.Prop(new Thing.Bound(b1), totalMember),
                        Op.GT,
                        new Value.Literal(new BigDecimal("10000"), "$10,000", "USD"))),
                new ConditionItem.Line(new Clause.Exists(
                        new Thing.Bound(b0), paymentsRel, Filter.NONE,
                        new Window(Duration.ofDays(90), null, Window.WindowRelation.LAST),
                        Quantity.NONE))
        ));

        var rule = new RuleTree(
                "escalate large or stale debts",
                new ConditionGroup(GroupKind.All.INSTANCE, List.of(
                        new ConditionItem.Intro(intro0),
                        new ConditionItem.Intro(intro1),
                        new ConditionItem.Nested(anyOfGroup)
                )),
                List.of(new ActionResolution.Compiled(new Action(new ActionId("escalate-to-collections"),
                        Map.of("target",
                                new ActionArg.ThingRef(new Thing.Bound(b0)))))),
                ActionMode.COMPILED,
                "Rule: escalate large or stale debts\n..."
        );

        assertEquals("escalate large or stale debts", rule.name());
        assertEquals(3, rule.conditions().items().size());
        assertInstanceOf(ConditionItem.Intro.class, rule.conditions().items().get(0));
        assertEquals(1, rule.actions().size());
    }

    @Test
    void introduction_free_vs_related() {
        var b0 = new BindingId(0);
        var b1 = new BindingId(1);
        var customerType = new TypeId("billing", "Customer");
        var invoiceType = new TypeId("billing", "Invoice");
        var invoicesRel = new RelationId(customerType, "invoices");

        var free = new Introduction(b0, customerType, null,
                new Introduction.Origin.Free(Filter.NONE));
        var related = new Introduction(b1, invoiceType, null,
                new Introduction.Origin.Related(b0, invoicesRel, Filter.NONE));

        assertInstanceOf(Introduction.Origin.Free.class, free.origin());
        assertInstanceOf(Introduction.Origin.Related.class, related.origin());
        assertEquals(b0, ((Introduction.Origin.Related) related.origin()).from());
    }

    @Test
    void group_kind_variants() {
        assertNotNull(GroupKind.All.INSTANCE);
        assertNotNull(GroupKind.Any.INSTANCE);
        assertNotNull(GroupKind.None.INSTANCE);
        assertNotNull(GroupKind.ExactlyOne.INSTANCE);

        var atLeast = new GroupKind.AtLeast(2);
        assertEquals(2, atLeast.n());
    }

    @Test
    void condition_group_immutable() {
        var group = new ConditionGroup(GroupKind.All.INSTANCE, List.of(
                new ConditionItem.Line(new Clause.Compare(
                        new Value.Literal(1, "1", null), Op.EQ,
                        new Value.Literal(1, "1", null)))
        ));
        assertThrows(UnsupportedOperationException.class, () -> group.items().clear());
    }

    @Test
    void action_arg_variants() {
        var thingRef = new ActionArg.ThingRef(new Thing.Bound(new BindingId(0)));
        var literal = new ActionArg.Literal(new Value.Literal("hello", "hello", null));
        assertInstanceOf(ActionArg.ThingRef.class, thingRef);
        assertInstanceOf(ActionArg.Literal.class, literal);
    }

    @Test
    void definition_tree_construction() {
        var b0 = new BindingId(0);
        var orderType = new TypeId("billing", "Order");

        var def = new DefinitionTree(
                new DefinitionId("large-order"),
                "large",
                orderType,
                new ConditionGroup(GroupKind.All.INSTANCE, List.of(
                        new ConditionItem.Line(new Clause.Compare(
                                new Value.Prop(new Thing.Bound(b0),
                                        new MemberId(orderType, "amount")),
                                Op.GT,
                                new Value.Literal(new BigDecimal("5000"), "$5,000", "USD")))
                )),
                "Definition: an order is large if..."
        );

        assertEquals("large-order", def.id().id());
        assertEquals("large", def.adjective());
        assertEquals(orderType, def.subjectType());
    }

    @Test
    void rule_tree_actions_immutable() {
        var rule = new RuleTree(
                "test",
                new ConditionGroup(GroupKind.All.INSTANCE, List.of()),
                List.of(),
                ActionMode.COMPILED,
                "Rule: test"
        );
        assertThrows(UnsupportedOperationException.class, () -> rule.actions().add(null));
    }
}
