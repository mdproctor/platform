package io.casehub.rule.language.drl;

import io.casehub.rule.language.ReflectionModelProvider;
import io.casehub.rule.language.api.ActionId;
import io.casehub.rule.language.api.EnumValueId;
import io.casehub.rule.language.api.MemberId;
import io.casehub.rule.language.api.ModelDescriptor;
import io.casehub.rule.language.api.RelationId;
import io.casehub.rule.language.api.TypeId;
import io.casehub.rule.language.api.ActionMode;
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
import io.casehub.rule.language.api.tree.RuleTree;
import io.casehub.rule.language.api.tree.Thing;
import io.casehub.rule.language.api.tree.Value;
import io.casehub.rule.language.testmodel.Customer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.kie.api.KieServices;
import org.kie.api.builder.Message;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DrlIntegrationTest {

    static ModelDescriptor descriptor;
    static DroolsTarget target;

    @BeforeAll
    static void setup() {
        descriptor = new ReflectionModelProvider().build("billing", Customer.class);
        target = DroolsTarget.ephemeral("io.casehub.test.rules");
    }

    @Test
    void emitted_drl_builds_in_kie() {
        var rule = DrlPlannerTest.buildEscalateRule();
        var drl = DrlCompiler.compile(rule, target, descriptor);

        var kieServices = KieServices.Factory.get();
        var kfs = kieServices.newKieFileSystem();
        kfs.write("src/main/resources/rules/test.drl", drl);

        var builder = kieServices.newKieBuilder(kfs);
        builder.buildAll();

        var results = builder.getResults();
        var errors = results.getMessages(Message.Level.ERROR);
        assertTrue(errors.isEmpty(),
                "DRL should compile without errors. DRL:\n" + drl + "\nErrors: " + errors);
    }

    @Test
    void simple_rule_builds() {
        var b0 = new BindingId(0);
        var customerType = new TypeId("billing", "Customer");

        var intro = new Introduction(b0, customerType, null,
                new Introduction.Origin.Free(Filter.NONE));

        var rule = new RuleTree("simple test",
                new ConditionGroup(GroupKind.All.INSTANCE, List.of(
                        new ConditionItem.Intro(intro)
                )),
                List.of(new ActionResolution.Compiled(new Action(new ActionId("log"),
                        Map.of("target", new ActionArg.ThingRef(new Thing.Bound(b0)))))),
                ActionMode.COMPILED,
                "Rule: simple test");

        var drl = DrlCompiler.compile(rule, target, descriptor);
        assertNotNull(drl);
        assertTrue(drl.contains("rule \"simple test\""));

        var kieServices = KieServices.Factory.get();
        var kfs = kieServices.newKieFileSystem();
        kfs.write("src/main/resources/rules/simple.drl", drl);
        var builder = kieServices.newKieBuilder(kfs);
        builder.buildAll();
        var errors = builder.getResults().getMessages(Message.Level.ERROR);
        assertTrue(errors.isEmpty(),
                "DRL:\n" + drl + "\nErrors: " + errors);
    }

    @Test
    void count_aggregate_drl_compiles_in_kie() {
        var overdueValue = new EnumValueId(
                new MemberId(new TypeId("billing", "Invoice"), "status"), "OVERDUE");
        var b0           = new BindingId(0);
        var customerType = new TypeId("billing", "Customer");
        var invoicesRel  = new RelationId(customerType, "invoices");

        var intro0 = new Introduction(b0, customerType, null,
                                      new Introduction.Origin.Free(Filter.NONE));
        var countClause = new Clause.Compare(
                new Value.Aggregate(AggregateKind.COUNT, new Thing.Bound(b0), invoicesRel,
                                    null, new Filter(List.of(overdueValue)), null),
                Op.GE,
                new Value.Literal(new java.math.BigDecimal("6"), "6", null));

        var rule = new RuleTree("count aggregate",
                                new ConditionGroup(GroupKind.All.INSTANCE, List.of(
                                        new ConditionItem.Intro(intro0),
                                        new ConditionItem.Line(countClause)
                                                                                  )),
                                List.of(new ActionResolution.Compiled(new Action(new ActionId("escalate"),
                                                   Map.of("target", new ActionArg.ThingRef(new Thing.Bound(b0)))))),
                                ActionMode.COMPILED,
                                "Rule: count aggregate\n...");

        var drl = DrlCompiler.compile(rule, target, descriptor);

        var kieServices = KieServices.Factory.get();
        var kfs         = kieServices.newKieFileSystem();
        kfs.write("src/main/resources/rules/count-agg.drl", drl);
        var builder = kieServices.newKieBuilder(kfs);
        builder.buildAll();
        var errors = builder.getResults().getMessages(Message.Level.ERROR);
        assertTrue(errors.isEmpty(),
                   "Count aggregate DRL should compile. DRL:\n" + drl + "\nErrors: " + errors);
    }

    @Test
    void sum_aggregate_drl_compiles_in_kie() {
        var b0           = new BindingId(0);
        var customerType = new TypeId("billing", "Customer");
        var invoiceType  = new TypeId("billing", "Invoice");
        var invoicesRel  = new RelationId(customerType, "invoices");
        var totalMember  = new MemberId(invoiceType, "total");

        var intro0 = new Introduction(b0, customerType, null,
                                      new Introduction.Origin.Free(Filter.NONE));
        var sumClause = new Clause.Compare(
                new Value.Aggregate(AggregateKind.SUM, new Thing.Bound(b0), invoicesRel,
                                    totalMember, null, null),
                Op.GT,
                new Value.Literal(new java.math.BigDecimal("10000"), "10000", null));

        var rule = new RuleTree("sum aggregate",
                                new ConditionGroup(GroupKind.All.INSTANCE, List.of(
                                        new ConditionItem.Intro(intro0),
                                        new ConditionItem.Line(sumClause)
                                                                                  )),
                                List.of(new ActionResolution.Compiled(new Action(new ActionId("escalate"),
                                                   Map.of("target", new ActionArg.ThingRef(new Thing.Bound(b0)))))),
                                ActionMode.COMPILED,
                                "Rule: sum aggregate\n...");

        var drl = DrlCompiler.compile(rule, target, descriptor);

        var kieServices = KieServices.Factory.get();
        var kfs         = kieServices.newKieFileSystem();
        kfs.write("src/main/resources/rules/sum-agg.drl", drl);
        var builder = kieServices.newKieBuilder(kfs);
        builder.buildAll();
        var errors = builder.getResults().getMessages(Message.Level.ERROR);
        assertTrue(errors.isEmpty(),
                   "Sum aggregate DRL should compile. DRL:\n" + drl + "\nErrors: " + errors);
    }

}
