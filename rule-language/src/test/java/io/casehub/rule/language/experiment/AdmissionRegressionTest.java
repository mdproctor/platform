package io.casehub.rule.language.experiment;

import io.casehub.rule.language.ClauseChecker;
import io.casehub.rule.language.Lexicon;
import io.casehub.rule.language.LexiconBuilder;
import io.casehub.rule.language.ReflectionModelProvider;
import io.casehub.rule.language.admission.InMemoryAdmissionStore;
import io.casehub.rule.language.api.*;
import io.casehub.rule.language.api.tree.Clause;
import io.casehub.rule.language.matching.StatementMatcher;
import io.casehub.rule.language.matching.TierConfig;
import io.casehub.rule.language.testmodel.Customer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

@Tag("experiment")
class AdmissionRegressionTest {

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
    void admittedEntryDoesNotAffectOtherStatements() {
        var store = new InMemoryAdmissionStore();
        var matcher = new StatementMatcher(checker, lexicon, billing,
                TierConfig.strictOnly(), store);

        String stmt1 = "the invoice total is over $10,000";
        String stmt2 = "the credit score is under 500";

        var result1Before = matcher.match(stmt1, customerType, "default");
        var result2Before = matcher.match(stmt2, customerType, "default");

        assertInstanceOf(MatchResult.Accepted.class, result1Before);
        assertInstanceOf(MatchResult.Accepted.class, result2Before);

        var accepted1 = (MatchResult.Accepted) result1Before;
        store.admit(new ExactStatementEntry(
                stmt1.toLowerCase(), accepted1.tree(), StatementKind.CONDITION,
                List.of(), "v1"), "default", "default");

        var result2After = matcher.match(stmt2, customerType, "default");
        assertInstanceOf(MatchResult.Accepted.class, result2After);
        var after = (MatchResult.Accepted) result2After;
        assertEquals(((MatchResult.Accepted) result2Before).tree(), after.tree(),
                "Admitting stmt1 should not change stmt2's reading");
    }
}
