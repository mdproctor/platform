package io.casehub.rule.language.verification;

import io.casehub.rule.language.Lexicon;
import io.casehub.rule.language.LexiconBuilder;
import io.casehub.rule.language.ReflectionModelProvider;
import io.casehub.rule.language.api.*;
import io.casehub.rule.language.api.MatchResult.VerificationResult;
import io.casehub.rule.language.api.tree.*;
import io.casehub.rule.language.testmodel.Customer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class VerificationPipelineTest {

    static ModelDescriptor billing;
    static Lexicon lexicon;
    static TypeId customerType;
    static RelationId invoiceRelId;
    static MemberId totalMember;

    @BeforeAll
    static void buildModel() {
        billing = new ReflectionModelProvider().build("billing", Customer.class);
        lexicon = LexiconBuilder.build(billing);
        customerType = new TypeId("billing", "Customer");

        totalMember = billing.propertiesOf("Invoice").stream()
                .filter(p -> p.javaName().equals("total")).findFirst().orElseThrow().memberId();

        var invoiceRel = billing.relationsOf("Customer").stream()
                .filter(r -> r.targetType().equals("Invoice"))
                .findFirst().orElseThrow();
        invoiceRelId = new RelationId(invoiceRel.memberId().owner(), invoiceRel.memberId().name());
    }

    @Test
    void allVerifiersRunOnValidTree() {
        var tree = new Clause.Compare(
                new Value.Prop(
                        new Thing.Nav(new Thing.Bound(new BindingId(0)), invoiceRelId),
                        totalMember),
                Op.GT,
                new Value.Literal(10000, "$10,000", null));

        VerificationResult result = VerificationPipeline.verify(
                tree, "the invoice total is over $10,000",
                lexicon, billing, List.of(), customerType);
        assertTrue(result.passed(), "Valid tree should pass all verifiers: " + result.failures());
    }

    @Test
    void failuresFromMultipleVerifiersCollected() {
        // Self-comparison (construction) + dropped negation (conservation)
        var prop = new Value.Prop(new Thing.Bound(new BindingId(0)), totalMember);
        var tree = new Clause.Compare(prop, Op.GT, prop);

        VerificationResult result = VerificationPipeline.verify(
                tree, "not the total is over itself",
                lexicon, billing, List.of(), customerType);
        assertFalse(result.passed(), "Should collect failures from multiple verifiers");
        assertTrue(result.failures().size() >= 2,
                "Should have failures from construction and conservation: " + result.failures());
    }

    @Test
    void rejectionOnAnyFailure() {
        var prop = new Value.Prop(new Thing.Bound(new BindingId(0)), totalMember);
        var tree = new Clause.Compare(prop, Op.GT, prop);

        VerificationResult result = VerificationPipeline.verify(
                tree, "the total is over the total",
                lexicon, billing, List.of(), customerType);
        assertFalse(result.passed());
    }
}
