package io.casehub.rule.language.drl;

import io.casehub.rule.language.api.*;
import io.casehub.rule.language.api.tree.*;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class RecencyDrlTest {

    static final BindingId B0 = new BindingId(0);
    static final BindingId B1 = new BindingId(1);
    static final TypeId CUSTOMER = new TypeId("billing", "Customer");
    static final TypeId PAYMENT = new TypeId("billing", "Payment");
    static final RelationId PAYMENTS = new RelationId(CUSTOMER, "payments");
    static final MemberId DATE = new MemberId(PAYMENT, "date");

    @Test
    void select_compiles_to_drl() {
        var intro = new Introduction(B0, CUSTOMER, null,
                new Introduction.Origin.Free(Filter.NONE));
        var intro1 = new Introduction(B1, PAYMENT, null,
                new Introduction.Origin.Related(B0, PAYMENTS, Filter.NONE));

        var rule = new RuleTree("recency test",
                new ConditionGroup(GroupKind.All.INSTANCE, List.of(
                        new ConditionItem.Intro(intro),
                        new ConditionItem.Intro(intro1)
                )),
                List.of(new ActionResolution.Compiled(new Action(new ActionId("check"),
                        Map.of("target", new ActionArg.ThingRef(new Thing.Bound(B0)))))),
                ActionMode.COMPILED,
                "Rule: recency test");

        var drl = DrlCompiler.compile(rule,
                DroolsTarget.ephemeral("io.test"),
                new io.casehub.rule.language.ReflectionModelProvider()
                        .build("billing", io.casehub.rule.language.testmodel.Customer.class));

        assertNotNull(drl);
        assertTrue(drl.contains("rule \"recency test\""));
        assertTrue(drl.contains("$b0"));
    }
}
