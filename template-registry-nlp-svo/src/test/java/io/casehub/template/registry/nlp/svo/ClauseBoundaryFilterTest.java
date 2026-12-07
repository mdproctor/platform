package io.casehub.template.registry.nlp.svo;

import io.casehub.template.registry.AnnotatedToken;
import io.casehub.template.registry.MatchingStrategy;
import io.casehub.template.registry.NlpTokenizer;
import io.casehub.template.registry.TemplateDefinition;
import io.casehub.template.registry.TemplateNamespace;
import io.casehub.yaml.core.resolver.VariableConstraint;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ClauseBoundaryFilterTest {

    private static NlpTokenizer tokenizer;
    private static SvoMatchingStrategy strategy;
    private static MatchingStrategy.Index index;

    @BeforeAll
    static void setup() {
        tokenizer = new OpenNlpTokenizer();
        strategy = new SvoMatchingStrategy(new LemmaTextNormaliser(tokenizer));
        Map<String, TemplateDefinition> templates = new LinkedHashMap<>();
        templates.put("vote", TemplateDefinition.builder("vote")
                .pattern("I ${decision} this ${subject}[ because ${rationale}]")
                .variable("decision", VariableConstraint.enumOf("approve", "reject", "abstain"))
                .variable("subject", VariableConstraint.string())
                .variable("rationale", VariableConstraint.string().optional())
                .build());
        templates.put("escalate", TemplateDefinition.builder("escalate")
                .pattern("Escalating to ${target}[ due to ${reason}]")
                .variable("target", VariableConstraint.string())
                .variable("reason", VariableConstraint.string().optional())
                .build());
        index = strategy.buildIndex(new TemplateNamespace("test", templates), tokenizer);
    }

    private List<MatchingStrategy.CompleteMatch> matchAndFilter(String input) {
        List<AnnotatedToken> tokens = tokenizer.tokenize(input);
        MatchingStrategy.CompleteMatches matches = strategy.matchAllComplete(index, tokens, true, 10_000);
        return ClauseBoundaryFilter.filter(matches.matches());
    }

    @Test
    void validMatch_passes() {
        var filtered = matchAndFilter("I approve this design");
        assertEquals(1, filtered.size());
    }

    @Test
    void conditionalClause_filtered() {
        var filtered = matchAndFilter("I approve this design only if the tests pass");
        assertTrue(filtered.isEmpty());
    }

    @Test
    void negationWithVerb_filtered() {
        var filtered = matchAndFilter("Escalating to the security team is not needed");
        assertTrue(filtered.isEmpty());
    }

    @Test
    void coordinatingConjunction_filtered() {
        var filtered = matchAndFilter("I approve this design but only under certain conditions");
        assertTrue(filtered.isEmpty());
    }

    @Test
    void becauseRationale_keepsValidAlignment() {
        var filtered = matchAndFilter("I approve this design because it looks good");
        assertEquals(1, filtered.size());
        assertTrue(filtered.get(0).slots().containsKey("rationale"));
    }

    @Test
    void truncatedInput_noCompleteMatch() {
        var filtered = matchAndFilter("I approve this");
        assertTrue(filtered.isEmpty());
    }
}
