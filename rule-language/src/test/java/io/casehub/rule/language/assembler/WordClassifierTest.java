package io.casehub.rule.language.assembler;

import io.casehub.rule.language.Lexicon;
import io.casehub.rule.language.LexiconBuilder;
import io.casehub.rule.language.ReflectionModelProvider;
import io.casehub.rule.language.api.ModelDescriptor;
import io.casehub.rule.language.testmodel.Customer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class WordClassifierTest {

    static ModelDescriptor billing;
    static Lexicon lexicon;

    @BeforeAll
    static void buildModel() {
        billing = new ReflectionModelProvider().build("billing", Customer.class);
        lexicon = LexiconBuilder.build(billing);
    }

    @Test
    void modelWordClassifiedAsModel() {
        assertEquals(WordCategory.MODEL, WordClassifier.classify("customer", lexicon, billing));
        assertEquals(WordCategory.MODEL, WordClassifier.classify("invoice", lexicon, billing));
    }

    @Test
    void enumValueClassifiedAsModel() {
        assertEquals(WordCategory.MODEL, WordClassifier.classify("overdue", lexicon, billing));
    }

    @Test
    void negationClassifiedAsCritical() {
        assertEquals(WordCategory.CRITICAL, WordClassifier.classify("not", lexicon, billing));
        assertEquals(WordCategory.CRITICAL, WordClassifier.classify("over", lexicon, billing));
    }

    @Test
    void articleClassifiedAsGlue() {
        assertEquals(WordCategory.GLUE, WordClassifier.classify("the", lexicon, billing));
        assertEquals(WordCategory.GLUE, WordClassifier.classify("is", lexicon, billing));
        assertEquals(WordCategory.GLUE, WordClassifier.classify("of", lexicon, billing));
    }

    @Test
    void numberClassifiedAsLiteral() {
        assertEquals(WordCategory.LITERAL, WordClassifier.classify("$10,000", lexicon, billing));
        assertEquals(WordCategory.LITERAL, WordClassifier.classify("500", lexicon, billing));
    }

    @Test
    void unknownWordClassifiedAsUnknown() {
        assertEquals(WordCategory.UNKNOWN, WordClassifier.classify("frobnicator", lexicon, billing));
        assertEquals(WordCategory.UNKNOWN, WordClassifier.classify("borrower", lexicon, billing));
    }
}
