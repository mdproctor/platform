package io.casehub.rule.language.experiment;

import io.casehub.rule.language.Lexicon;
import io.casehub.rule.language.LexiconBuilder;
import io.casehub.rule.language.ReflectionModelProvider;
import io.casehub.rule.language.api.*;
import io.casehub.rule.language.api.MatchResult.VerificationFailure;
import io.casehub.rule.language.api.tree.*;
import io.casehub.rule.language.verification.ConstructionRules;
import io.casehub.rule.language.verification.TreeConservationCheck;
import io.casehub.rule.language.testmodel.Customer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@Tag("experiment")
class VerificationGateTest {

    static ModelDescriptor billing;
    static Lexicon lexicon;

    @BeforeAll
    static void buildModel() {
        billing = new ReflectionModelProvider().build("billing", Customer.class);
        lexicon = LexiconBuilder.build(billing);
    }

    @Test
    void selfComparisonCaughtByConstructionRules() {
        var totalMember = billing.propertiesOf("Invoice").stream()
                .filter(p -> p.javaName().equals("total")).findFirst().orElseThrow().memberId();
        var prop = new Value.Prop(new Thing.Bound(new BindingId(0)), totalMember);
        var tree = new Clause.Compare(prop, Op.GT, prop);

        List<VerificationFailure> failures = ConstructionRules.check(tree, billing);
        assertFalse(failures.isEmpty(), "Self-comparison should be caught by construction rules");
    }

    @Test
    void droppedNegationCaughtByConservation() {
        var totalMember = billing.propertiesOf("Invoice").stream()
                .filter(p -> p.javaName().equals("total")).findFirst().orElseThrow().memberId();
        var tree = new Clause.Compare(
                new Value.Prop(new Thing.Bound(new BindingId(0)), totalMember),
                Op.GT,
                new Value.Literal(10000, "$10,000", null));

        List<VerificationFailure> failures = TreeConservationCheck.check(
                tree, "the invoice total is not over $10,000", lexicon);
        assertFalse(failures.isEmpty(), "Dropped negation should be caught by conservation");
    }
}
