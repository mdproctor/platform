package io.casehub.rule.language.verification;

import io.casehub.rule.language.Lexicon;
import io.casehub.rule.language.LexiconBuilder;
import io.casehub.rule.language.ReflectionModelProvider;
import io.casehub.rule.language.api.*;
import io.casehub.rule.language.api.MatchResult.VerificationFailure;
import io.casehub.rule.language.api.tree.*;
import io.casehub.rule.language.testmodel.Customer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class TreeConservationCheckTest {

    static ModelDescriptor billing;
    static Lexicon lexicon;
    static PropertyDescriptor totalProp;
    static PropertyDescriptor statusProp;
    static RelationId invoiceRelId;

    @BeforeAll
    static void buildModel() {
        billing = new ReflectionModelProvider().build("billing", Customer.class);
        lexicon = LexiconBuilder.build(billing);

        totalProp = billing.propertiesOf("Invoice").stream()
                .filter(p -> p.javaName().equals("total"))
                .findFirst().orElseThrow();
        statusProp = billing.propertiesOf("Invoice").stream()
                .filter(p -> p.javaName().equals("status"))
                .findFirst().orElseThrow();

        var invoiceRel = billing.relationsOf("Customer").stream()
                .filter(r -> r.targetType().equals("Invoice"))
                .findFirst().orElseThrow();
        invoiceRelId = new RelationId(invoiceRel.memberId().owner(), invoiceRel.memberId().name());
    }

    @Test
    void correctTreePassesConservation() {
        var tree = new Clause.Compare(
                new Value.Prop(
                        new Thing.Nav(new Thing.Bound(new BindingId(0)), invoiceRelId),
                        totalProp.memberId()),
                Op.GT,
                new Value.Literal(10000, "$10,000", null));

        List<VerificationFailure> failures = TreeConservationCheck.check(
                tree, "the invoice total is over $10,000", lexicon);
        assertTrue(failures.isEmpty(), "Correct tree should pass: " + failures);
    }

    @Test
    void droppedNegationFails() {
        var tree = new Clause.Compare(
                new Value.Prop(new Thing.Bound(new BindingId(0)), totalProp.memberId()),
                Op.GT,
                new Value.Literal(10000, "$10,000", null));

        List<VerificationFailure> failures = TreeConservationCheck.check(
                tree, "the invoice total is not over $10,000", lexicon);
        assertFalse(failures.isEmpty(), "Dropped negation should fail");
        assertTrue(failures.stream().anyMatch(f -> f.message().contains("not")));
    }

    @Test
    void betweenClausePreservesBoundaryWords() {
        var tree = new Clause.Between(
                new Value.Prop(new Thing.Bound(new BindingId(0)), totalProp.memberId()),
                new Value.Literal(1000, "$1,000", null),
                new Value.Literal(5000, "$5,000", null));

        List<VerificationFailure> failures = TreeConservationCheck.check(
                tree, "the invoice total is between $1,000 and $5,000", lexicon);
        assertTrue(failures.isEmpty(), "Between clause should pass: " + failures);
    }

    @Test
    void surplusCriticalWordFails() {
        var tree = new Clause.Compare(
                new Value.Prop(new Thing.Bound(new BindingId(0)), totalProp.memberId()),
                Op.GT,
                new Value.Literal(10000, "$10,000", null));

        List<VerificationFailure> failures = TreeConservationCheck.check(
                tree, "not the total is over $10,000", lexicon);
        assertFalse(failures.isEmpty(), "Surplus negation should fail");
    }
}
