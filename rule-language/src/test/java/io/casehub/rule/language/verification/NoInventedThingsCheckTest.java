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

class NoInventedThingsCheckTest {

    static ModelDescriptor billing;
    static TypeId customerType;
    static RelationId invoiceRelId;

    @BeforeAll
    static void buildModel() {
        billing = new ReflectionModelProvider().build("billing", Customer.class);
        customerType = new TypeId("billing", "Customer");

        var invoiceRel = billing.relationsOf("Customer").stream()
                .filter(r -> r.targetType().equals("Invoice"))
                .findFirst().orElseThrow();
        invoiceRelId = new RelationId(invoiceRel.memberId().owner(), invoiceRel.memberId().name());
    }

    @Test
    void rootTypeBoundImplicitly() {
        var totalMember = billing.propertiesOf("Customer").stream()
                .filter(p -> p.javaName().equals("creditScore")).findFirst().orElseThrow().memberId();
        var tree = new Clause.Compare(
                new Value.Prop(new Thing.Bound(new BindingId(0)), totalMember),
                Op.GT,
                new Value.Literal(500, "500", null));

        List<VerificationFailure> failures = NoInventedThingsCheck.check(
                tree, List.of(), billing, customerType);
        assertTrue(failures.isEmpty(), "Root type should be bound implicitly: " + failures);
    }

    @Test
    void oneRelationFromRootAccepted() {
        // "the invoice total" — Invoice reachable from Customer via one relation
        var totalMember = billing.propertiesOf("Invoice").stream()
                .filter(p -> p.javaName().equals("total")).findFirst().orElseThrow().memberId();
        var tree = new Clause.Compare(
                new Value.Prop(
                        new Thing.Nav(new Thing.Bound(new BindingId(0)), invoiceRelId),
                        totalMember),
                Op.GT,
                new Value.Literal(10000, "$10,000", null));

        List<VerificationFailure> failures = NoInventedThingsCheck.check(
                tree, List.of(), billing, customerType);
        assertTrue(failures.isEmpty(), "One relation from root should pass: " + failures);
    }
}
