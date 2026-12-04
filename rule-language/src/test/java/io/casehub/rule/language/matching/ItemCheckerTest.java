package io.casehub.rule.language.matching;

import io.casehub.rule.language.ClauseChecker;
import io.casehub.rule.language.Lexicon;
import io.casehub.rule.language.LexiconBuilder;
import io.casehub.rule.language.ReflectionModelProvider;
import io.casehub.rule.language.api.*;
import io.casehub.rule.language.api.tree.Clause;
import io.casehub.rule.language.testmodel.Customer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ItemCheckerTest {

    static ModelDescriptor billing;
    static Lexicon lexicon;
    static ClauseChecker checker;
    static TypeId customerType;

    @BeforeAll
    static void buildModel() {
        billing = new ReflectionModelProvider().build("billing", Customer.class);
        lexicon = LexiconBuilder.build(billing);
        checker = ClauseChecker.forModel(billing);
        customerType = new TypeId("billing", "Customer");
    }

    @Test
    void singleLineDelegatesToClauseChecker() {
        var itemChecker = new ItemChecker(checker);
        ItemResult result = itemChecker.check(
                List.of("the invoice total is over $10,000"),
                customerType, lexicon, billing);
        assertTrue(result.accepted(), "Single valid line should be accepted: " + result);
        assertEquals(1, result.trees().size());
        assertInstanceOf(Clause.Compare.class, result.trees().get(0));
    }

    @Test
    void singleLineRejectedPassesThrough() {
        var itemChecker = new ItemChecker(checker);
        ItemResult result = itemChecker.check(
                List.of("the frobnicator exceeds 9000"),
                customerType, lexicon, billing);
        assertFalse(result.accepted());
    }

    @Test
    void multipleValidLinesProduceMultipleTrees() {
        var itemChecker = new ItemChecker(checker);
        ItemResult result = itemChecker.check(
                List.of("the invoice total is over $10,000",
                        "the credit score is under 500"),
                customerType, lexicon, billing);
        assertTrue(result.accepted(), "Both lines valid should be accepted: " + result);
        assertEquals(2, result.trees().size());
    }

    @Test
    void anyRejectedLineRejectsItem() {
        var itemChecker = new ItemChecker(checker);
        ItemResult result = itemChecker.check(
                List.of("the invoice total is over $10,000",
                        "the frobnicator is broken"),
                customerType, lexicon, billing);
        assertFalse(result.accepted(), "One rejected line should reject the whole item");
    }
}
