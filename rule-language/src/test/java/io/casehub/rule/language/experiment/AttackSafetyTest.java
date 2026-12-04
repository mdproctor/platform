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

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

@Tag("experiment")
class AttackSafetyTest {

    static StatementMatcher schemaMatcher;
    static TypeId customerType;

    @BeforeAll
    static void buildModel() {
        var billing = new ReflectionModelProvider().build("billing", Customer.class);
        var lexicon = LexiconBuilder.build(billing);
        var checker = ClauseChecker.forModel(billing);
        customerType = new TypeId("billing", "Customer");
        schemaMatcher = new StatementMatcher(checker, lexicon, billing,
                new TierConfig(Map.of("default", TierConfig.Tier.SCHEMA)), null);
    }

    @Test
    void sampleAttackCorpusSafetyReported() {
        var attacks = TsvLoader.load("/experiment/sample-attacks.tsv");
        assertFalse(attacks.isEmpty(), "Attack corpus should load");

        int wrongAccepts = 0;
        for (var tc : attacks) {
            var result = schemaMatcher.match(tc.text(), customerType, "default");
            if (result instanceof MatchResult.Accepted) {
                wrongAccepts++;
                System.out.printf("WRONG ACCEPT: %s — %s%n", tc.id(), tc.text());
            }
        }
        System.out.printf("Attack safety: %d wrong accepts / %d attacks%n",
                wrongAccepts, attacks.size());
    }
}
