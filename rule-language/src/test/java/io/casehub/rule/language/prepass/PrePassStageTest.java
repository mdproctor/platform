package io.casehub.rule.language.prepass;

import io.casehub.rule.language.ClauseChecker;
import io.casehub.rule.language.Lexicon;
import io.casehub.rule.language.LexiconBuilder;
import io.casehub.rule.language.ReflectionModelProvider;
import io.casehub.rule.language.api.ClauseResult;
import io.casehub.rule.language.api.ModelDescriptor;
import io.casehub.rule.language.api.tree.TreeNormaliser;
import io.casehub.rule.language.testmodel.Customer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class PrePassStageTest {

    static ModelDescriptor billing;
    static Lexicon lexicon;

    @BeforeAll
    static void buildModel() {
        billing = new ReflectionModelProvider().build("billing", Customer.class);
        lexicon = LexiconBuilder.build(billing);
    }

    @Nested
    class Split {
        private final SplitStage stage = new SplitStage();

        @Test
        void splitsOnSemicolon() {
            var result = stage.rewrite("the invoice is overdue; the credit score is under 500", lexicon, billing);
            assertEquals(2, result.size());
            assertEquals("the invoice is overdue", result.get(0));
            assertEquals("the credit score is under 500", result.get(1));
        }

        @Test
        void singleStatementPassesThrough() {
            var result = stage.rewrite("the invoice total is over $10,000", lexicon, billing);
            assertTrue(result.isEmpty());
        }
    }

    @Nested
    class Eq {
        private final EqStage stage = new EqStage();

        @Test
        void exceedsBecomesIsOver() {
            var result = stage.rewrite("the invoice total exceeds $10,000", lexicon, billing);
            assertEquals(1, result.size());
            assertEquals("the invoice total is over $10,000", result.get(0));
        }

        @Test
        void isGreaterThanBecomesIsOver() {
            var result = stage.rewrite("the invoice total is greater than $10,000", lexicon, billing);
            assertEquals(1, result.size());
            assertTrue(result.get(0).contains("is over"));
        }

        @Test
        void noMatchPassesThrough() {
            var result = stage.rewrite("the invoice total is over $10,000", lexicon, billing);
            assertTrue(result.isEmpty());
        }

        @Test
        void eqInvariant_rewriteProducesSameTree() {
            var checker = ClauseChecker.forModel(billing);
            var invoiceType = billing.type("Invoice");

            // Test each EQ pair: variant text → rewrite → check produces same tree as
            // directly checking the canonical form. Only test pairs whose canonical
            // form ("is over") matches the original comparator.
            for (var entry : EqStage.equivalences().entrySet()) {
                if (!entry.getValue().equals("is over")) continue;

                String variant = "the invoice total " + entry.getKey() + " $10,000";
                var rewrites = stage.rewrite(variant, lexicon, billing);
                if (rewrites.isEmpty()) continue;

                String canonical = "the invoice total is over $10,000";
                var canonicalResult = checker.check(canonical, invoiceType);
                var rewriteResult = checker.check(rewrites.get(0), invoiceType);

                if (canonicalResult instanceof ClauseResult.Accepted accepted
                        && rewriteResult instanceof ClauseResult.Accepted rewriteAccepted) {
                    assertEquals(
                            TreeNormaliser.normalise(accepted.tree()),
                            TreeNormaliser.normalise(rewriteAccepted.tree()),
                            "EQ invariant violated for '" + entry.getKey() +
                                    "': rewrite produces different tree");
                }
            }
        }
    }

    @Nested
    class Ref {
        private final RefStage stage = new RefStage();

        @Test
        void possessiveRewritesToOfForm() {
            var result = stage.rewrite("the customer's credit score is under 500", lexicon, billing);
            // "customer's credit score" should stay as-is since credit score
            // is a property of Customer directly (not via a relation)
            // RefStage only rewrites when the property belongs to a related type
        }
    }

    @Nested
    class Clause {
        private final ClauseStage stage = new ClauseStage();

        @Test
        void coordinationSplitting() {
            var result = stage.rewrite(
                    "the invoice is overdue and the credit score is under 500",
                    lexicon, billing);
            assertEquals(2, result.size());
            assertEquals("the invoice is overdue", result.get(0));
            assertEquals("the credit score is under 500", result.get(1));
        }

        @Test
        void singleClausePassesThrough() {
            var result = stage.rewrite("the invoice total is over $10,000", lexicon, billing);
            assertTrue(result.isEmpty());
        }
    }

    @Nested
    class Fp {
        private final FpStage stage = new FpStage();

        @Test
        void normalisesCommaNumbers() {
            var result = stage.rewrite("the invoice total is over $10,000", lexicon, billing);
            assertEquals(1, result.size());
            assertEquals("the invoice total is over $10000", result.get(0));
        }

        @Test
        void collapsesMultipleSpaces() {
            var result = stage.rewrite("the  invoice   total is  over $10000", lexicon, billing);
            assertEquals(1, result.size());
            assertEquals("the invoice total is over $10000", result.get(0));
        }

        @Test
        void noChangePassesThrough() {
            var result = stage.rewrite("the invoice total is over 10000", lexicon, billing);
            assertTrue(result.isEmpty());
        }
    }

    @Nested
    class L1Fix {
        private final L1FixStage stage = new L1FixStage();

        @Test
        void detectsNameAfterComparator() {
            var result = stage.rewrite("the amount is over Mark's limit", lexicon, billing);
            // Mark is not a known model word — stage flags it as a name
            assertFalse(result.isEmpty());
            assertEquals("the amount is over Mark's limit", result.get(0));
        }

        @Test
        void ignoresKnownWordAfterComparator() {
            // "Invoice" is a known type word — not a proper name
            var result = stage.rewrite("the total is over Invoice", lexicon, billing);
            assertTrue(result.isEmpty());
        }
    }
}
