package io.casehub.rule.language.assembler;

import io.casehub.rule.language.ClauseChecker;
import io.casehub.rule.language.Lexicon;
import io.casehub.rule.language.LexiconBuilder;
import io.casehub.rule.language.ReflectionModelProvider;
import io.casehub.rule.language.api.ClauseResult;
import io.casehub.rule.language.api.ModelDescriptor;
import io.casehub.rule.language.testmodel.Customer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class AssemblerTest {

    static ModelDescriptor billing;
    static Lexicon lexicon;
    static ClauseChecker checker;
    static Assembler assembler;

    @BeforeAll
    static void buildModel() {
        billing = new ReflectionModelProvider().build("billing", Customer.class);
        lexicon = LexiconBuilder.build(billing);
        checker = ClauseChecker.forModel(billing);
        assembler = new Assembler(checker);
    }

    @Test
    void allKnownWordsProducesTree() {
        var result = assembler.assemble(
                "the invoice total is over $10,000",
                billing.type("Invoice"), lexicon, billing);
        assertInstanceOf(ClauseResult.Accepted.class, result,
                "All known words should produce a tree: " + result);
    }

    @Test
    void unknownWordRejects() {
        var result = assembler.assemble(
                "the frobnicator is over 9000",
                billing.type("Invoice"), lexicon, billing);
        assertInstanceOf(ClauseResult.Rejected.class, result);
        var rejected = (ClauseResult.Rejected) result;
        assertEquals("frobnicator", rejected.diagnostic().token());
    }

    @Test
    void stateClauseWithKnownWords() {
        var result = assembler.assemble(
                "the invoice is overdue",
                billing.type("Invoice"), lexicon, billing);
        assertInstanceOf(ClauseResult.Accepted.class, result,
                "State clause with known words should be accepted: " + result);
    }
}
