package io.casehub.rule.language.experiment;

import io.casehub.rule.language.ClauseChecker;
import io.casehub.rule.language.Lexicon;
import io.casehub.rule.language.LexiconBuilder;
import io.casehub.rule.language.ReflectionModelProvider;
import io.casehub.rule.language.api.*;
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
class TierCoverageTest {

    static ModelDescriptor billing;
    static Lexicon lexicon;
    static StatementMatcher strictMatcher;
    static StatementMatcher schemaMatcher;
    static TypeId customerType;

    @BeforeAll
    static void buildModel() {
        billing = new ReflectionModelProvider().build("billing", Customer.class);
        lexicon = LexiconBuilder.build(billing);
        var checker = ClauseChecker.forModel(billing);
        customerType = new TypeId("billing", "Customer");
        strictMatcher = new StatementMatcher(checker, lexicon, billing,
                TierConfig.strictOnly(), null);
        schemaMatcher = new StatementMatcher(checker, lexicon, billing,
                new TierConfig(Map.of("default", TierConfig.Tier.SCHEMA)), null);
    }

    @Test
    void sampleCorpusCoverageReported() {
        var cases = TsvLoader.load("/experiment/sample-sentences.tsv");
        assertFalse(cases.isEmpty(), "Sample corpus should load");

        int strictAccepted = 0;
        int schemaAccepted = 0;

        for (var tc : cases) {
            if (!"cond".equals(tc.kind())) continue;
            var strictResult = strictMatcher.match(tc.text(), customerType, "default");
            if (strictResult instanceof MatchResult.Accepted) strictAccepted++;
            var schemaResult = schemaMatcher.match(tc.text(), customerType, "default");
            if (schemaResult instanceof MatchResult.Accepted) schemaAccepted++;
        }

        long condCount = cases.stream().filter(c -> "cond".equals(c.kind())).count();
        System.out.printf("Tier coverage: strict=%d/%d, schema=%d/%d%n",
                strictAccepted, condCount, schemaAccepted, condCount);
        assertTrue(condCount > 0, "Should have condition test cases");
    }
}
