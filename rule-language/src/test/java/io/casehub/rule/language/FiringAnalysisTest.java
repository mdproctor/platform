package io.casehub.rule.language;

import io.casehub.rule.language.api.ActionId;
import io.casehub.rule.language.api.ActionMode;
import io.casehub.rule.language.api.EnumValueId;
import io.casehub.rule.language.api.MemberId;
import io.casehub.rule.language.api.RelationId;
import io.casehub.rule.language.api.TypeId;
import io.casehub.rule.language.api.tree.Action;
import io.casehub.rule.language.api.tree.ActionArg;
import io.casehub.rule.language.api.tree.ActionResolution;
import io.casehub.rule.language.api.tree.BindingId;
import io.casehub.rule.language.api.tree.Clause;
import io.casehub.rule.language.api.tree.ConditionGroup;
import io.casehub.rule.language.api.tree.ConditionItem;
import io.casehub.rule.language.api.tree.Filter;
import io.casehub.rule.language.api.tree.GroupKind;
import io.casehub.rule.language.api.tree.Introduction;
import io.casehub.rule.language.api.tree.Op;
import io.casehub.rule.language.api.tree.Quantity;
import io.casehub.rule.language.api.tree.RuleTree;
import io.casehub.rule.language.api.tree.Thing;
import io.casehub.rule.language.api.tree.Value;
import io.casehub.rule.language.api.tree.Window;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FiringAnalysisTest {

    static final BindingId B0 = new BindingId(0);
    static final BindingId B1 = new BindingId(1);
    static final TypeId CUSTOMER = new TypeId("billing", "Customer");
    static final TypeId INVOICE = new TypeId("billing", "Invoice");
    static final RelationId INVOICES = new RelationId(CUSTOMER, "invoices");
    static final RelationId PAYMENTS = new RelationId(CUSTOMER, "payments");
    static final MemberId TOTAL = new MemberId(INVOICE, "total");
    static final MemberId STATUS = new MemberId(INVOICE, "status");

    @Test
    void action_on_customer_makes_customer_forEach() {
        var rule = buildEscalateRule(B0);
        var result = FiringAnalysis.of(rule);
        assertTrue(result.isForEach(B0));
        assertFalse(result.isForEach(B1));
    }

    @Test
    void action_on_invoice_makes_invoice_forEach() {
        var rule = buildEscalateRule(B1);
        var result = FiringAnalysis.of(rule);
        assertTrue(result.isForEach(B1));
    }

    @Test
    void no_action_bindings_means_first_is_forEach() {
        var rule = new RuleTree("test",
                new ConditionGroup(GroupKind.All.INSTANCE, List.of(
                        new ConditionItem.Intro(new Introduction(B0, CUSTOMER, null,
                                new Introduction.Origin.Free(Filter.NONE)))
                )),
                List.of(),
                ActionMode.COMPILED,
                "Rule: test");
        var result = FiringAnalysis.of(rule);
        assertTrue(result.isForEach(B0));
    }

    @Test
    void existential_bindings_identified() {
        var rule = buildEscalateRule(B0);
        var result = FiringAnalysis.of(rule);
        var existentials = result.existentialBindings();
        assertTrue(existentials.contains(B1));
        assertFalse(existentials.contains(B0));
    }

    @Test
    void all_bindings_reported() {
        var rule = buildEscalateRule(B0);
        var result = FiringAnalysis.of(rule);
        assertEquals(2, result.allBindings().size());
        assertTrue(result.allBindings().contains(B0));
        assertTrue(result.allBindings().contains(B1));
    }

    @Test
    void mcp_normalised_binding_references_detected() {
        var conditions = new ConditionGroup(GroupKind.All.INSTANCE, List.of(
                new ConditionItem.Intro(new Introduction(B0, CUSTOMER, null,
                                                         new Introduction.Origin.Free(Filter.NONE)))));

        var mcpAction = new ActionResolution.McpNormalised(
                "tool_name", Map.of("customerId", "$0"), "do something with the customer");
        var rule = new RuleTree("mcp-test", conditions,
                                List.of(mcpAction), ActionMode.MCP_NORMALISED, "source");

        var result = FiringAnalysis.of(rule);
        assertTrue(result.isForEach(B0));
    }

    @Test
    void mcp_normalised_field_access_binding_detected() {
        var conditions = new ConditionGroup(GroupKind.All.INSTANCE, List.of(
                new ConditionItem.Intro(new Introduction(B0, CUSTOMER, null,
                                                         new Introduction.Origin.Free(Filter.NONE)))));

        var mcpAction = new ActionResolution.McpNormalised(
                "tool_name", Map.of("name", "$0.name"), "get the customer name");
        var rule = new RuleTree("mcp-field-test", conditions,
                                List.of(mcpAction), ActionMode.MCP_NORMALISED, "source");

        var result = FiringAnalysis.of(rule);
        assertTrue(result.isForEach(B0));
    }


    private RuleTree buildEscalateRule(BindingId actionTarget) {
        var overdueValue = new EnumValueId(STATUS, "OVERDUE");

        var intro0 = new Introduction(B0, CUSTOMER, null,
                new Introduction.Origin.Free(Filter.NONE));
        var intro1 = new Introduction(B1, INVOICE, null,
                new Introduction.Origin.Related(B0, INVOICES,
                        new Filter(List.of(overdueValue))));

        var anyOfGroup = new ConditionGroup(GroupKind.Any.INSTANCE, List.of(
                new ConditionItem.Line(new Clause.Compare(
                        new Value.Prop(new Thing.Bound(B1), TOTAL),
                        Op.GT,
                        new Value.Literal(new BigDecimal("10000"), "$10,000", "USD"))),
                new ConditionItem.Line(new Clause.Exists(
                        new Thing.Bound(B0), PAYMENTS, Filter.NONE,
                        new Window(Duration.ofDays(90), null, Window.WindowRelation.LAST),
                        Quantity.NONE))
        ));

        return new RuleTree(
                "escalate large or stale debts",
                new ConditionGroup(GroupKind.All.INSTANCE, List.of(
                        new ConditionItem.Intro(intro0),
                        new ConditionItem.Intro(intro1),
                        new ConditionItem.Nested(anyOfGroup)
                )),
                List.of(new ActionResolution.Compiled(new Action(new ActionId("escalate"),
                        Map.of("target",
                                new ActionArg.ThingRef(new Thing.Bound(actionTarget)))))),
                ActionMode.COMPILED,
                "Rule: escalate large or stale debts\n..."
        );
    }
}
