package io.casehub.rule.language.drl;

import io.casehub.rule.language.api.*;
import io.casehub.rule.language.api.tree.*;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class DateDistanceDrlTest {

    static final BindingId B0 = new BindingId(0);
    static final TypeId INVOICE = new TypeId("billing", "Invoice");
    static final MemberId DUE_DATE = new MemberId(INVOICE, "dueDate");
    static final MemberId PAYMENT_DATE = new MemberId(new TypeId("billing", "Payment"), "date");

    @Test
    void date_distance_clause_compiles_to_drl() {
        var intro = new Introduction(B0, INVOICE, null,
                new Introduction.Origin.Free(Filter.NONE));

        var clause = new Clause.DateRelation(
                new Value.Prop(new Thing.Bound(B0), DUE_DATE),
                DateOp.WITHIN_OF,
                Duration.ofDays(7),
                new Value.Prop(new Thing.Bound(B0), PAYMENT_DATE));

        var rule = new RuleTree("date distance test",
                new ConditionGroup(GroupKind.All.INSTANCE, List.of(
                        new ConditionItem.Intro(intro),
                        new ConditionItem.Line(clause)
                )),
                List.of(), ActionMode.COMPILED, "Rule: date distance test");

        var drl = DrlCompiler.compile(rule,
                DroolsTarget.ephemeral("io.test"),
                new io.casehub.rule.language.ReflectionModelProvider()
                        .build("billing", io.casehub.rule.language.testmodel.Customer.class));

        assertNotNull(drl);
        assertTrue(drl.contains("rule \"date distance test\""));
    }
}
