package io.casehub.rule.language.matching;

import io.casehub.rule.language.ClauseChecker;
import io.casehub.rule.language.Lexicon;
import io.casehub.rule.language.LexiconBuilder;
import io.casehub.rule.language.ReflectionModelProvider;
import io.casehub.rule.language.api.*;
import io.casehub.rule.language.testmodel.Customer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class StatementMatcherTest {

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
    void strictMatchAccepted() {
        var matcher = new StatementMatcher(checker, lexicon, billing,
                TierConfig.strictOnly(), null);
        MatchResult result = matcher.match(
                "the invoice total is over $10,000", customerType, "default");
        assertInstanceOf(MatchResult.Accepted.class, result,
                "Strict match should be accepted: " + result);
        var accepted = (MatchResult.Accepted) result;
        assertEquals(MatchResult.TierSource.STRICT, accepted.source());
    }

    @Test
    void schemaMatchWithEqRewriteStillStrict() {
        // WordClasses normalisation handles "exceeds" at the strict tier,
        // so this is accepted as STRICT, not SCHEMA
        var schemaConfig = new TierConfig(Map.of("test", TierConfig.Tier.SCHEMA));
        var matcher = new StatementMatcher(checker, lexicon, billing,
                schemaConfig, null);
        MatchResult result = matcher.match(
                "the invoice total exceeds $10,000", customerType, "test");
        assertInstanceOf(MatchResult.Accepted.class, result);
        var accepted = (MatchResult.Accepted) result;
        assertEquals(MatchResult.TierSource.STRICT, accepted.source());
    }

    @Test
    void strictShortCircuitsSchema() {
        var schemaConfig = new TierConfig(Map.of("test", TierConfig.Tier.SCHEMA));
        var matcher = new StatementMatcher(checker, lexicon, billing,
                schemaConfig, null);
        MatchResult result = matcher.match(
                "the invoice total is over $10,000", customerType, "test");
        assertInstanceOf(MatchResult.Accepted.class, result);
        var accepted = (MatchResult.Accepted) result;
        assertEquals(MatchResult.TierSource.STRICT, accepted.source(),
                "Strict match should short-circuit schema");
    }

    @Test
    void unmatchedWithDiagnostics() {
        var matcher = new StatementMatcher(checker, lexicon, billing,
                TierConfig.strictOnly(), null);
        MatchResult result = matcher.match(
                "the frobnicator exceeds 9000", customerType, "default");
        assertInstanceOf(MatchResult.Unmatched.class, result);
    }

    @Test
    void tierConfigDefaultsToStrict() {
        var config = TierConfig.strictOnly();
        assertEquals(TierConfig.Tier.STRICT, config.tierFor("anything"));
    }
}
