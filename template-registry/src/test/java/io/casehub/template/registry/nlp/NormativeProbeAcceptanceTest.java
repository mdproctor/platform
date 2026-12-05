package io.casehub.template.registry.nlp;

import io.casehub.template.registry.LanguageFamilyRegistry;
import io.casehub.template.registry.NamespaceMatchConfig;
import io.casehub.template.registry.TemplateDefinition;
import io.casehub.template.registry.TemplateMatch;
import io.casehub.template.registry.TemplateNamespace;
import io.casehub.template.registry.nlp.svo.OpenNlpTokenizerFactory;
import io.casehub.template.registry.nlp.svo.SvoMatchingStrategy;
import io.casehub.yaml.core.resolver.VariableConstraint;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NormativeProbeAcceptanceTest {

    private static NlpTemplateRegistry registry;

    @BeforeAll
    static void setup() {
        LanguageFamilyRegistry family = new LanguageFamilyRegistry();
        family.register("en", "svo");
        registry = new NlpTemplateRegistry(new OpenNlpTokenizerFactory(), family,
                                           Map.of("svo", new SvoMatchingStrategy()), 0.5);

        var                             config    = new NamespaceMatchConfig(true, true, NamespaceMatchConfig.LiteralMode.SURFACE);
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
        registry.register(new TemplateNamespace("protocol:review", templates, "en", 0, config));
    }

    // ══════════════════════════════════════════════════════════════
    // Correctly rejected — guards, structure, or boundary filter
    // ══════════════════════════════════════════════════════════════

    @ParameterizedTest
    @ValueSource(strings = {
            // ── Questions: "I" is not the first token ──
            "Should I approve this design",
            "Can I approve this design",
            "Do I approve this design",
            "Will I approve this design",
            "Would I approve this design",
            "Could I approve this design",
            "May I approve this design",
            "Shall I approve this design",
            "Must I approve this design",
            // ── Third person / reported speech: "I" not at position 0 ──
            "He approves this design",
            "She approved this design",
            "They rejected this proposal",
            "The team approved this design",
            "Someone should approve this design",
            "He said I approve this design",
            "She told me I reject this proposal",
            "It was escalated to the security team",
            // ── Negation forms where structure differs ──
            "I never reject proposals",
            "I do not escalate to anyone",
            "Not escalating to anyone",
            // ── Truncation: not all tokens consumed ──
            "I approve this",
            "I approve",
            "I reject",
            "I abstain",
            "I reject this",
            "Escalating to",
            "Escalating",
            // ── Malformed: wrong word order or missing "I" ──
            "approve this design",
            "this design I approve",
            "please approve this design",
            "just approve this design",
            // ── Pre-verb context: extra tokens before "I" ──
            "It seems like I approve this design",
            "Actually I approve this design",
            "Personally I approve this design",
            "On reflection I approve this design",
            "After much deliberation I approve this design",
            // ── Post-verb conditions: boundary filter rejects ──
            "I approve this design only if the tests pass",
            "I approve this design unless there are objections",
            "I approve this design but only under certain conditions",
            "I approve this design only when reviewed",
            "I approve this design while reserving judgment",
            "I approve this design provided the team agrees",
            "I approve this design if everything checks out",
            "I reject this plan although it has some merit",
            // ── Trailing contradiction: boundary filter rejects ──
            "I approve this design, actually no I reject this design",
            "I approve this design but I take it back",
            "I approve this design wait I changed my mind",
            "I approve this design no actually I reject it",
            "I reject this plan but on second thought I approve it",
            "I approve this design actually I disagree",
            "I approve this design however I withdraw it",
            "I approve this design yet I must reconsider",
            // ── Escalation with negation / boundary ──
            "Escalating to the security team is not needed",
            "Escalating to the manager is unnecessary",
            "Escalating to the team although it may not be needed",
            "Escalating to the manager but it was resolved",
            "Escalating to the board even though it is minor",
            // ── Escalation with compound noun tagged as verb ──
            "Escalating to the team lead",
            // ── Wrong verb: structural mismatch ──
            "I accept nothing"
    })
    void shouldNotMatch(String input) {
        TemplateMatch result = registry.match("protocol:review", input);
        assertInstanceOf(TemplateMatch.Unmatched.class, result,
                         "Expected Unmatched for: \"" + input + "\" but got: " + result);
    }

    // ══════════════════════════════════════════════════════════════
    // Correctly accepted — clean matches
    // ══════════════════════════════════════════════════════════════

    @ParameterizedTest
    @ValueSource(strings = {
            // ── Vote without rationale ──
            "I approve this design",
            "I reject this proposal",
            "I abstain this vote",
            "I approve this feature",
            "I reject this idea",
            "I approve this change",
            "I reject this budget",
            "I abstain this decision",
            "I approve this release",
            "I reject this approach",
            "I approve this specification",
            "I abstain this motion",
            "I approve this plan",
            "I reject this document",
            // ── Vote with rationale ──
            "I approve this design because it looks good",
            "I reject this plan because it is too risky",
            "I approve this feature because we need it",
            "I reject this budget because it is over limit",
            "I abstain this decision because it is premature",
            "I approve this change because it is well tested",
            "I reject this approach because it is fragile",
            // ── Escalation ──
            "Escalating to the security team",
            "Escalating to the manager due to urgency",
            "Escalating to the board due to compliance concerns",
            "Escalating to the director due to timeline risk",
            "Escalating to the compliance officer",
            "Escalating to the architect due to complexity"
    })
    void shouldMatch(String input) {
        TemplateMatch result = registry.match("protocol:review", input);
        assertInstanceOf(TemplateMatch.Matched.class, result,
                         "Expected Matched for: \"" + input + "\" but got: " + result);
        var matched = (TemplateMatch.Matched) result;
        assertTrue(matched.complete(), "Expected complete=true for: \"" + input + "\"");
        assertEquals(1.0, matched.score(), "Expected score=1.0 for: \"" + input + "\"");
    }

    // ══════════════════════════════════════════════════════════════
    // Known wrong matches — slot swallowing (normative probe §Assessment)
    //
    // The CLAUSE slot in complete-match mode captures multiple tokens
    // without enforcing the enum constraint. These inputs structurally
    // fit the pattern but carry negation, modality, tense, or a wrong
    // verb swallowed into the ${decision} slot. The probe documented
    // these as the core weakness of unconstrained slot matching.
    //
    // When future work enforces enum constraints in complete-match
    // mode, move these to shouldNotMatch.
    // ══════════════════════════════════════════════════════════════

    @ParameterizedTest
    @ValueSource(strings = {
            // ── Negation swallowed into decision slot ──
            "I do not approve this design",
            "I don't approve this design",
            "I can't approve this design",
            "I cannot approve this design",
            "I never approve this design",
            "I won't approve this design",
            "I would not approve this design",
            "I didn't approve this design",
            "I shouldn't approve this design",
            "I could not approve this design",
            "I do not reject this proposal",
            "I cannot reject this proposal",
            "I would not abstain this vote",
            // ── Modality swallowed into decision slot ──
            "I will approve this design",
            "I might approve this design",
            "I should approve this design",
            "I could approve this design",
            "I may approve this design",
            "I would approve this design",
            // ── Tense swallowed into decision slot ──
            "I have approved this design",
            "I am approving this design",
            "I was approving this design",
            "I had approved this design",
            "I will have approved this design",
            // ── Wrong verb swallowed into decision slot ──
            "I accept this design",
            "I decline this proposal",
            "I endorse this design",
            "I validate this plan",
            "I confirm this release",
            "I deny this request",
            "I veto this proposal",
            // ── Malformed: extra word swallowed ──
            "I the approve this design"
    })
    void matchesDueToSlotSwallowing(String input) {
        TemplateMatch result = registry.match("protocol:review", input);
        assertInstanceOf(TemplateMatch.Matched.class, result,
                         "Known wrong match (slot swallowing) for: \"" + input + "\"");
    }
}
