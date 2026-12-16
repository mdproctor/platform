package io.casehub.rule.language.drl;

import io.casehub.rule.language.FiringAnalysis;
import io.casehub.rule.language.ReflectionModelProvider;
import io.casehub.rule.language.api.ActionId;
import io.casehub.rule.language.api.ActionMode;
import io.casehub.rule.language.api.EnumValueId;
import io.casehub.rule.language.api.MemberId;
import io.casehub.rule.language.api.ModelDescriptor;
import io.casehub.rule.language.api.RelationId;
import io.casehub.rule.language.api.TypeId;
import io.casehub.rule.language.api.tree.Action;
import io.casehub.rule.language.api.tree.ActionArg;
import io.casehub.rule.language.api.tree.ActionResolution;
import io.casehub.rule.language.api.tree.AggregateKind;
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
import io.casehub.rule.language.testmodel.Customer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DrlPlannerTest {

    static final BindingId B0 = new BindingId(0);
    static final BindingId B1 = new BindingId(1);
    static final TypeId CUSTOMER = new TypeId("billing", "Customer");
    static final TypeId INVOICE = new TypeId("billing", "Invoice");
    static final RelationId INVOICES = new RelationId(CUSTOMER, "invoices");
    static final RelationId PAYMENTS = new RelationId(CUSTOMER, "payments");
    static final MemberId TOTAL = new MemberId(INVOICE, "total");
    static final MemberId STATUS = new MemberId(INVOICE, "status");

    static ModelDescriptor descriptor;
    static RuleTree escalateRule;
    static FiringAnalysis.FiringResult firingResult;
    static DroolsTarget ephemeralTarget;

    @BeforeAll
    static void setup() {
        descriptor = new ReflectionModelProvider().build("billing", Customer.class);
        escalateRule = buildEscalateRule();
        firingResult = FiringAnalysis.of(escalateRule);
        ephemeralTarget = DroolsTarget.ephemeral("io.casehub.test.rules");
    }

    @Test
    void escalate_rule_plan() {
        var plan = DrlPlanner.plan(escalateRule, firingResult, ephemeralTarget, descriptor);
        assertEquals(2, plan.patterns().size());
        var customerPattern = plan.patterns().stream()
                .filter(p -> p.bindingId().equals(B0)).findFirst().orElseThrow();
        assertFalse(customerPattern.existential());
        var invoicePattern = plan.patterns().stream()
                .filter(p -> p.bindingId().equals(B1)).findFirst().orElseThrow();
        assertTrue(invoicePattern.existential());
    }

    @Test
    void plan_has_consequences() {
        var plan = DrlPlanner.plan(escalateRule, firingResult, ephemeralTarget, descriptor);
        assertFalse(plan.consequences().isEmpty());
        assertTrue(plan.consequences().get(0).contains("actions"));
    }

    @Test
    void plan_package_from_target() {
        var plan = DrlPlanner.plan(escalateRule, firingResult, ephemeralTarget, descriptor);
        assertEquals("io.casehub.test.rules", plan.packageName());
    }

    @Test
    void drl_emitter_produces_valid_text() {
        var plan = DrlPlanner.plan(escalateRule, firingResult, ephemeralTarget, descriptor);
        var drl = DrlEmitter.emit(plan);
        assertTrue(drl.contains("rule \"escalate large or stale debts\""));
        assertTrue(drl.contains("when"));
        assertTrue(drl.contains("then"));
        assertTrue(drl.contains("end"));
        assertTrue(drl.contains("$b0"));
        assertTrue(drl.contains("exists"));
    }

    @Test
    void drl_compiler_end_to_end() {
        var drl = DrlCompiler.compile(escalateRule, ephemeralTarget, descriptor);
        assertNotNull(drl);
        assertTrue(drl.contains("rule \"escalate large or stale debts\""));
        assertTrue(drl.contains("channels[\"actions\"]"));
    }

    @Test
    void count_aggregate_produces_accumulate() {
        var overdueValue = new EnumValueId(STATUS, "OVERDUE");
        var intro0 = new Introduction(B0, CUSTOMER, null,
                                      new Introduction.Origin.Free(Filter.NONE));

        var countClause = new Clause.Compare(
                new Value.Aggregate(AggregateKind.COUNT, new Thing.Bound(B0), INVOICES,
                                    null, new Filter(List.of(overdueValue)), null),
                Op.GT,
                new Value.Literal(new java.math.BigDecimal("5"), "5", null));

        var rule = new RuleTree("count test",
                                new ConditionGroup(GroupKind.All.INSTANCE, List.of(
                                        new ConditionItem.Intro(intro0),
                                        new ConditionItem.Line(countClause)
                                                                                  )),
                                List.of(new ActionResolution.Compiled(new Action(new ActionId("escalate"),
                                                   Map.of("target", new ActionArg.ThingRef(new Thing.Bound(B0)))))),
                                ActionMode.COMPILED,
                                "Rule: count test\n...");

        var fr   = FiringAnalysis.of(rule);
        var plan = DrlPlanner.plan(rule, fr, ephemeralTarget, descriptor);
        assertFalse(plan.accumulates().isEmpty(), "Should produce an accumulate block");
        var acc = plan.accumulates().get(0);
        assertEquals("count", acc.function());
        assertEquals(">", acc.constraintOp());
        assertEquals("5", acc.constraintValue());
    }

    @Test
    void sum_aggregate_produces_accumulate_with_property() {
        var intro0 = new Introduction(B0, CUSTOMER, null,
                                      new Introduction.Origin.Free(Filter.NONE));

        var sumClause = new Clause.Compare(
                new Value.Aggregate(AggregateKind.SUM, new Thing.Bound(B0), INVOICES,
                                    TOTAL, null, null),
                Op.GT,
                new Value.Literal(new java.math.BigDecimal("10000"), "$10,000", null));

        var rule = new RuleTree("sum test",
                                new ConditionGroup(GroupKind.All.INSTANCE, List.of(
                                        new ConditionItem.Intro(intro0),
                                        new ConditionItem.Line(sumClause)
                                                                                  )),
                                List.of(new ActionResolution.Compiled(new Action(new ActionId("escalate"),
                                                   Map.of("target", new ActionArg.ThingRef(new Thing.Bound(B0)))))),
                                ActionMode.COMPILED,
                                "Rule: sum test\n...");

        var fr   = FiringAnalysis.of(rule);
        var plan = DrlPlanner.plan(rule, fr, ephemeralTarget, descriptor);
        assertFalse(plan.accumulates().isEmpty());
        var acc = plan.accumulates().get(0);
        assertEquals("sum", acc.function());
        assertNotNull(acc.propertyBinding());
        assertTrue(acc.propertyBinding().contains("total"));
    }


    static RuleTree buildEscalateRule() {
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
                List.of(new ActionResolution.Compiled(new Action(new ActionId("escalate-to-collections"),
                        Map.of("target",
                                new ActionArg.ThingRef(new Thing.Bound(B0)))))),
                ActionMode.COMPILED,
                "Rule: escalate large or stale debts\n..."
        );
    }

    @Test
    void mcp_normalised_emits_structured_json_consequence() {
        var conditions = new ConditionGroup(GroupKind.All.INSTANCE, List.of(
                new ConditionItem.Intro(new Introduction(B0, CUSTOMER, null,
                                                         new Introduction.Origin.Free(Filter.NONE)))));

        var mcpAction = new ActionResolution.McpNormalised(
                "household_toggleLight",
                Map.of("roomId", "$0.roomId", "state", "on"),
                "turn on the lights");
        var rule = new RuleTree("lights-on", conditions,
                                List.of(mcpAction), ActionMode.MCP_NORMALISED, "source");

        var firingResult = FiringAnalysis.of(rule);
        var target       = new DroolsTarget("test.pkg", false);
        var plan         = DrlPlanner.plan(rule, firingResult, target, descriptor);

        assertEquals(1, plan.consequences().size());
        String consequence = plan.consequences().get(0);
        assertTrue(consequence.contains("mcp-normalised"), "Expected mcp-normalised in: " + consequence);
        assertTrue(consequence.contains("household_toggleLight"), "Expected tool name in: " + consequence);
        assertTrue(consequence.contains("$b0.getRoomId()"), "Expected binding ref in: " + consequence);
    }

    @Test
    void mcp_normalised_literal_params_embedded() {
        var conditions = new ConditionGroup(GroupKind.All.INSTANCE, List.of(
                new ConditionItem.Intro(new Introduction(B0, CUSTOMER, null,
                                                         new Introduction.Origin.Free(Filter.NONE)))));

        var mcpAction = new ActionResolution.McpNormalised(
                "notify", Map.of("message", "hello"), "send hello");
        var rule = new RuleTree("notify-rule", conditions,
                                List.of(mcpAction), ActionMode.MCP_NORMALISED, "source");

        var firingResult = FiringAnalysis.of(rule);
        var target       = new DroolsTarget("test.pkg", false);
        var plan         = DrlPlanner.plan(rule, firingResult, target, descriptor);

        assertEquals(1, plan.consequences().size());
        String consequence = plan.consequences().get(0);
        assertTrue(consequence.contains("hello"), "Expected literal value in: " + consequence);
        assertFalse(consequence.contains("$b"), "Should not have binding refs for literal-only params");
    }

}
