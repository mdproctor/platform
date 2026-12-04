package io.casehub.rule.language.verification;

import io.casehub.rule.language.ReflectionModelProvider;
import io.casehub.rule.language.api.*;
import io.casehub.rule.language.api.MatchResult.VerificationFailure;
import io.casehub.rule.language.api.tree.*;
import io.casehub.rule.language.testmodel.Customer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ConstructionRulesTest {

    static ModelDescriptor billing;

    @BeforeAll
    static void buildModel() {
        billing = new ReflectionModelProvider().build("billing", Customer.class);
    }

    @Test
    void validComparisonPasses() {
        var totalMember = billing.propertiesOf("Invoice").stream()
                .filter(p -> p.javaName().equals("total")).findFirst().orElseThrow().memberId();
        var tree = new Clause.Compare(
                new Value.Prop(new Thing.Bound(new BindingId(0)), totalMember),
                Op.GT,
                new Value.Literal(10000, "$10,000", null));

        List<VerificationFailure> failures = ConstructionRules.check(tree, billing);
        assertTrue(failures.isEmpty(), "Valid comparison should pass: " + failures);
    }

    @Test
    void selfComparisonFails() {
        var totalMember = billing.propertiesOf("Invoice").stream()
                .filter(p -> p.javaName().equals("total")).findFirst().orElseThrow().memberId();
        var prop = new Value.Prop(new Thing.Bound(new BindingId(0)), totalMember);
        var tree = new Clause.Compare(prop, Op.GT, prop);

        List<VerificationFailure> failures = ConstructionRules.check(tree, billing);
        assertFalse(failures.isEmpty(), "Self-comparison should fail");
        assertTrue(failures.stream().anyMatch(f -> f.message().toLowerCase().contains("self")));
    }

    @Test
    void sameThingSameBindingFails() {
        var tree = new Clause.SameThing(
                new Thing.Bound(new BindingId(0)),
                new Thing.Bound(new BindingId(0)),
                false);

        List<VerificationFailure> failures = ConstructionRules.check(tree, billing);
        assertFalse(failures.isEmpty(), "SameThing with identical bindings should fail");
    }
}
