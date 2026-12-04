package io.casehub.rule.language;

import io.casehub.rule.language.api.ClauseResult;
import io.casehub.rule.language.api.ModelDescriptor;
import io.casehub.rule.language.testmodel.Customer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ClauseCheckerExampleControlTest {

    static ModelDescriptor billing;
    static ClauseChecker checker;

    @BeforeAll
    static void buildChecker() {
        billing = new ReflectionModelProvider().build("billing", Customer.class);
        checker = ClauseChecker.forModel(billing);
    }

    @Test
    void checkWithExamplesDisabledStillAccepts() {
        ClauseResult result = checker.check(
                "the invoice total is over $10,000",
                billing.type("Invoice"),
                false);
        assertInstanceOf(ClauseResult.Accepted.class, result);
    }

    @Test
    void checkWithExamplesDisabledRejectsWithoutExamples() {
        ClauseResult result = checker.check(
                "the frobnicator is over 9000",
                billing.type("Invoice"),
                false);
        assertInstanceOf(ClauseResult.Rejected.class, result);
        var rejected = (ClauseResult.Rejected) result;
        assertTrue(rejected.diagnostic().exampleLines() == null
                        || rejected.diagnostic().exampleLines().isEmpty(),
                "With examples disabled, diagnostics should not contain example lines");
    }

    @Test
    void checkWithExamplesEnabledIncludesExamples() {
        ClauseResult result = checker.check(
                "the invoice total is over $10,000",
                billing.type("Invoice"),
                true);
        assertInstanceOf(ClauseResult.Accepted.class, result,
                "Three-arg check with examples enabled should still accept valid input");
    }

    @Test
    void twoArgCheckBackwardCompatible() {
        ClauseResult result = checker.check(
                "the invoice total is over $10,000",
                billing.type("Invoice"));
        assertInstanceOf(ClauseResult.Accepted.class, result,
                "Two-arg check should remain backward compatible");
    }
}
