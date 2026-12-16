package io.casehub.rule.language.tutorial;

import io.casehub.rule.language.ClauseChecker;
import io.casehub.rule.language.ReflectionModelProvider;
import io.casehub.rule.language.RuleParser;
import io.casehub.rule.language.api.ActionId;
import io.casehub.rule.language.api.ClauseResult;
import io.casehub.rule.language.api.ModelDescriptor;
import io.casehub.rule.language.api.TypeId;
import io.casehub.rule.language.api.ActionMode;
import io.casehub.rule.language.api.tree.Action;
import io.casehub.rule.language.api.tree.ActionResolution;
import io.casehub.rule.language.api.tree.BindingId;
import io.casehub.rule.language.api.tree.ConditionGroup;
import io.casehub.rule.language.api.tree.ConditionItem;
import io.casehub.rule.language.api.tree.Filter;
import io.casehub.rule.language.api.tree.GroupKind;
import io.casehub.rule.language.api.tree.Introduction;
import io.casehub.rule.language.api.tree.RuleTree;
import io.casehub.rule.language.drl.DrlCompiler;
import io.casehub.rule.language.drl.DroolsTarget;
import io.casehub.rule.language.tutorial.model.Claim;
import io.casehub.rule.language.tutorial.model.ClaimStatus;
import io.casehub.rule.language.tutorial.model.Coverage;
import io.casehub.rule.language.tutorial.model.CoverageType;
import io.casehub.rule.language.tutorial.model.Policy;
import io.casehub.rule.language.tutorial.model.PolicyStatus;
import io.casehub.rule.language.tutorial.model.Policyholder;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.kie.api.KieServices;
import org.kie.api.builder.Message;
import org.kie.api.runtime.Channel;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Insurance Claims Tutorial
 *
 * This test class demonstrates end-to-end NLP rule authoring for an
 * insurance domain. Each test method is a chapter — read them in order.
 *
 * The pipeline: define a domain model in Java → write rules in structured
 * English → the checker verifies each condition against the model → the
 * compiler generates Drools DRL → Drools executes the rules against real
 * data and produces business outcomes.
 *
 * The insurance domain has four entity types:
 *   Policyholder — the person insured (root entity)
 *   Policy       — an insurance policy with premium and expiry
 *   Claim        — a filed insurance claim with amount and status
 *   Coverage     — a coverage line with type, limit, and deductible
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class InsuranceRulesTutorialTest {

    static ModelDescriptor descriptor;
    static ClauseChecker checker;
    static RuleParser parser;
    static DroolsTarget target;

    @BeforeAll
    static void setup() {
        // Build the model descriptor from Java classes.
        // ReflectionModelProvider discovers types, properties, relations,
        // and enum values from the class structure.
        descriptor = new ReflectionModelProvider().build("insurance", Policyholder.class);

        // Build the clause checker — creates the lexicon and shape patterns.
        checker = ClauseChecker.forModel(descriptor);

        // Build the rule parser for full structured rule texts.
        parser = new RuleParser(descriptor);

        // DRL compilation target — ephemeral package for test rules.
        target = DroolsTarget.ephemeral("io.casehub.tutorial.rules");
    }

    // ── Chapter 1: The model is understood ─────────────────────

    @Test
    @Order(1)
    void buildModelAndChecker() {
        // The descriptor discovers all entity types reachable from
        // the root class (Policyholder) via List<T> getter methods.
        assertNotNull(descriptor.type("Policyholder"));
        assertNotNull(descriptor.type("Policy"));
        assertNotNull(descriptor.type("Claim"));
        assertNotNull(descriptor.type("Coverage"));
        assertNotNull(checker);
    }

    // ── Chapter 2: Natural language conditions are accepted ────

    @Test
    @Order(2)
    void checkClausesAreAccepted() {
        var root = descriptor.type("Policyholder");

        // COUNT aggregate — "how many denied claims does this person have?"
        var count = checker.check(
                "the number of denied claims of the policyholder is over 3", root);
        assertInstanceOf(ClauseResult.Accepted.class, count,
                "COUNT aggregate should be accepted: " + count);

        // HIGHEST aggregate — "what's the largest single claim?"
        var highest = checker.check(
                "the highest claim amount of the policyholder is over $50,000", root);
        assertInstanceOf(ClauseResult.Accepted.class, highest,
                "HIGHEST aggregate should be accepted: " + highest);

        // Possession + enum — "does this person have an expired policy?"
        var expired = checker.check(
                "the policyholder has an expired policy", root);
        assertInstanceOf(ClauseResult.Accepted.class, expired,
                "Possession with enum filter should be accepted: " + expired);

        // SUM aggregate — "what's the total coverage?"
        var sum = checker.check(
                "the sum of the coverage limit of the policyholder is under $100,000", root);
        assertInstanceOf(ClauseResult.Accepted.class, sum,
                "SUM aggregate should be accepted: " + sum);

        // Simple comparison — "is the risk score above a threshold?"
        var risk = checker.check(
                "the risk score is over 800", root);
        assertInstanceOf(ClauseResult.Accepted.class, risk,
                "Simple comparison should be accepted: " + risk);
    }
// ── Chapter 3: Rules compile to DRL ───────────────────────

    @Test
    @Order(3)
    void compileRulesToDrl() {
        // Each condition is checked against the model, then compiled to
        // Drools Rule Language. The generated DRL is what runs in production.

        String suspiciousDrl = compileRule("flag suspicious claimant",
                                           "the number of denied claims of the policyholder is over 3",
                                           "flag-suspicious");
        assertTrue(suspiciousDrl.contains("accumulate"),
                   "COUNT rule should produce an accumulate block:\n" + suspiciousDrl);

        String highValueDrl = compileRule("high value claim review",
                                          "the highest claim amount of the policyholder is over $50,000",
                                          "require-manual-review");
        assertTrue(highValueDrl.contains("max"),
                   "HIGHEST rule should use max() accumulate function:\n" + highValueDrl);

        String underInsuredDrl = compileRule("under insured warning",
                                             "the sum of the coverage limit of the policyholder is under $100,000",
                                             "coverage-gap-warning");
        assertTrue(underInsuredDrl.contains("sum"),
                   "SUM rule should use sum() accumulate function:\n" + underInsuredDrl);
    }

    private String compileRule(String ruleName, String condition, String actionId) {
        var checkResult = checker.check(condition, descriptor.type("Policyholder"));
        assertInstanceOf(ClauseResult.Accepted.class, checkResult,
                         "Condition should be accepted: " + checkResult);
        var clause = ((ClauseResult.Accepted) checkResult).tree();

        var rootType = new TypeId("insurance", "Policyholder");
        var b0       = new BindingId(0);
        var intro = new Introduction(b0, rootType, null,
                                     new Introduction.Origin.Free(Filter.NONE));

        var rule = new RuleTree(ruleName,
                                new ConditionGroup(GroupKind.All.INSTANCE, List.of(
                                        new ConditionItem.Intro(intro),
                                        new ConditionItem.Line(clause))),
                                List.of(new ActionResolution.Compiled(new Action(new ActionId(actionId), Map.of()))),
                                ActionMode.COMPILED,
                                "");
        return DrlCompiler.compile(rule, target, descriptor);
    }
// ── Chapter 4: Suspicious claimant is flagged ─────────────

    @Test
    @Order(4)
    void suspiciousClaimantIsFlagged() {
        // Alice has 5 denied claims — she should be flagged for investigation.
        var alice = new Policyholder("Alice", 500,
                                     List.of(activePolicy()),
                                     List.of(denied(1000), denied(2000), denied(500),
                                             denied(3000), denied(1500)),
                                     standardCoverages());
        var actions = fireRules(alice);
        assertTrue(actions.contains("flag-suspicious"),
                   "Policyholder with 5 denied claims should be flagged for investigation");

        // Bob has 2 denied claims — below the threshold, not flagged.
        var bob = new Policyholder("Bob", 500,
                                   List.of(activePolicy()),
                                   List.of(denied(1000), denied(2000)),
                                   standardCoverages());
        var bobActions = fireRules(bob);
        assertFalse(bobActions.contains("flag-suspicious"),
                    "Policyholder with only 2 denied claims should not be flagged");
    }

    // ── Chapter 5: High-value claims require review ───────────

    @Test
    @Order(5)
    void highValueClaimRequiresReview() {
        // Carol filed a $75,000 claim — requires senior adjuster review.
        var carol = new Policyholder("Carol", 600,
                                     List.of(activePolicy()),
                                     List.of(openClaim(75_000)),
                                     standardCoverages());
        var actions = fireRules(carol);
        assertTrue(actions.contains("require-manual-review"),
                   "$75k claim should require manual review");

        // Dan's largest claim is $30,000 — auto-adjudication is fine.
        var dan = new Policyholder("Dan", 600,
                                   List.of(activePolicy()),
                                   List.of(openClaim(30_000)),
                                   standardCoverages());
        var danActions = fireRules(dan);
        assertFalse(danActions.contains("require-manual-review"),
                    "$30k claim should not require manual review");
    }

    // ── Chapter 6: Under-insured policyholders get a warning ──

    @Test
    @Order(6)
    void underInsuredWarning() {
        // Eve has only $50,000 total coverage — below the $100k recommended minimum.
        var eve = new Policyholder("Eve", 500,
                                   List.of(activePolicy()),
                                   List.of(),
                                   List.of(coverage(CoverageType.LIABILITY, 30_000),
                                           coverage(CoverageType.COLLISION, 20_000)));
        var actions = fireRules(eve);
        assertTrue(actions.contains("coverage-gap-warning"),
                   "Policyholder with $50k total coverage should get a coverage gap warning");

        // Frank has $200,000 total coverage — well insured.
        var frank = new Policyholder("Frank", 500,
                                     List.of(activePolicy()),
                                     List.of(),
                                     List.of(coverage(CoverageType.LIABILITY, 100_000),
                                             coverage(CoverageType.COMPREHENSIVE, 100_000)));
        var frankActions = fireRules(frank);
        assertFalse(frankActions.contains("coverage-gap-warning"),
                    "Policyholder with $200k total coverage should not get a warning");
    }

    // ── Drools execution helper ───────────────────────────────

    private List<String> fireRules(Policyholder... policyholders) {
        String drl1 = compileRule("flag suspicious claimant",
                                  "the number of denied claims of the policyholder is over 3",
                                  "flag-suspicious");
        String drl2 = compileRule("high value claim review",
                                  "the highest claim amount of the policyholder is over $50,000",
                                  "require-manual-review");
        String drl3 = compileRule("under insured warning",
                                  "the sum of the coverage limit of the policyholder is under $100,000",
                                  "coverage-gap-warning");

        var kieServices = KieServices.Factory.get();
        var kfs         = kieServices.newKieFileSystem();
        kfs.write("src/main/resources/rules/suspicious.drl", drl1);
        kfs.write("src/main/resources/rules/high-value.drl", drl2);
        kfs.write("src/main/resources/rules/under-insured.drl", drl3);
        var builder = kieServices.newKieBuilder(kfs);
        builder.buildAll();
        var errors = builder.getResults().getMessages(Message.Level.ERROR);
        assertTrue(errors.isEmpty(), "DRL should compile: " + errors);

        var container = kieServices.newKieContainer(
                kieServices.getRepository().getDefaultReleaseId());
        var session = container.newKieSession();
        var actions = new ArrayList<String>();
        session.registerChannel("actions", (Channel) obj -> actions.add((String) obj));

        for (var ph : policyholders) {
            session.insert(ph);
        }
        session.fireAllRules();
        session.dispose();
        return actions;
    }

    // ── Test data factories ────────────────────────────────────

    private static Policy activePolicy() {
        return new Policy(new BigDecimal("1200"),
                          LocalDate.now().plusYears(1), PolicyStatus.ACTIVE);
    }

    private static Claim denied(int amount) {
        return new Claim(new BigDecimal(amount),
                         LocalDate.now().minusDays(30), ClaimStatus.DENIED);
    }

    private static Claim openClaim(int amount) {
        return new Claim(new BigDecimal(amount),
                         LocalDate.now().minusDays(7), ClaimStatus.OPEN);
    }

    private static Coverage coverage(CoverageType type, int limit) {
        return new Coverage(type, new BigDecimal(limit), new BigDecimal("500"));
    }

    private static List<Coverage> standardCoverages() {
        return List.of(
                coverage(CoverageType.LIABILITY, 100_000),
                coverage(CoverageType.COLLISION, 50_000));
    }


}
