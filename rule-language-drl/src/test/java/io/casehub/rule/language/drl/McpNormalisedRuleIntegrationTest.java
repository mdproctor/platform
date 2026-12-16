package io.casehub.rule.language.drl;

import io.casehub.platform.api.nlp.AtomicIntent;
import io.casehub.platform.api.nlp.ConfidenceScore;
import io.casehub.platform.api.nlp.IntentNormaliser;
import io.casehub.platform.api.nlp.IntentResolution;
import io.casehub.platform.api.nlp.ToolMapping;
import io.casehub.platform.api.nlp.ToolMappingRegistry;
import io.casehub.platform.nlp.intent.ReflexActionResolver;
import io.casehub.rule.language.ActionRegistry;
import io.casehub.rule.language.FiringAnalysis;
import io.casehub.rule.language.ReflectionModelProvider;
import io.casehub.rule.language.RuleParseResult;
import io.casehub.rule.language.RuleParser;
import io.casehub.rule.language.api.ActionMode;
import io.casehub.rule.language.api.ModelDescriptor;
import io.casehub.rule.language.api.tree.ActionResolution;
import io.casehub.rule.language.testmodel.Customer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class McpNormalisedRuleIntegrationTest {

    static ModelDescriptor billing;

    @BeforeAll
    static void setup() {
        billing = new ReflectionModelProvider().build("billing", Customer.class);
    }

    @Test
    void rule_with_mcp_normalised_action_parses_and_compiles_to_drl() {
        var intent = new AtomicIntent("escalate-customer", "billing", Set.of("customerId"));
        IntentNormaliser normaliser = (text, ns) -> new IntentResolution.Resolved(
                intent, ConfidenceScore.of(0.99),
                Map.of("customerId", "Customer"), 0);

        var toolMapping = new ToolMapping("escalate-customer", "billing",
                "billing_escalateCustomer", Map.of());
        ToolMappingRegistry registry = new ToolMappingRegistry() {
            @Override public void register(ToolMapping m) {}
            @Override public Optional<ToolMapping> resolve(String n, String ns) {
                return Optional.of(toolMapping);
            }
            @Override public Set<ToolMapping> allMappings(String ns) { return Set.of(toolMapping); }
        };

        var reflexResolver = new ReflexActionResolver(normaliser, registry, "billing");

        var parser = new RuleParser(billing, new ActionRegistry(), reflexResolver);
        var result = parser.parseRule("""
                Rule: escalate-high-credit
                action-mode: mcp-normalised
                When all of the following hold:
                - the customer's credit score is greater than 800
                then:
                - escalate the customer to collections
                """);

        assertInstanceOf(RuleParseResult.Accepted.class, result,
                "Parse failed: " + (result instanceof RuleParseResult.Rejected r ? r.diagnostics() : ""));
        var tree = ((RuleParseResult.Accepted) result).tree();

        assertEquals(1, tree.actions().size());
        assertEquals(ActionMode.MCP_NORMALISED, tree.actionMode());
        var mcp = (ActionResolution.McpNormalised) tree.actions().get(0);
        assertEquals("billing_escalateCustomer", mcp.toolName());
        assertEquals("escalate the customer to collections", mcp.sourceText());
        assertTrue(mcp.parameterTemplate().containsKey("customerId"),
                "Expected customerId in template: " + mcp.parameterTemplate());

        var firingResult = FiringAnalysis.of(tree);
        var target = new DroolsTarget("test.pkg", false);
        var plan = DrlPlanner.plan(tree, firingResult, target, billing);

        assertFalse(plan.consequences().isEmpty());
        String consequence = plan.consequences().get(0);
        assertTrue(consequence.contains("mcp-normalised"),
                "Expected mcp-normalised in: " + consequence);
        assertTrue(consequence.contains("billing_escalateCustomer"),
                "Expected tool name in: " + consequence);
    }

    @Test
    void compiled_action_still_works_end_to_end() {
        var actionRegistry = new ActionRegistry();
        actionRegistry.register(new io.casehub.rule.language.ActionForm(
                new io.casehub.rule.language.api.ActionId("flag"),
                "flag <Customer>",
                Map.of("target", new io.casehub.rule.language.api.TypeId("billing", "Customer"))));

        var parser = new RuleParser(billing, actionRegistry);
        var result = parser.parseRule("""
                Rule: flag-high-credit
                When all of the following hold:
                - the customer's credit score is greater than 800
                then:
                - flag the customer
                """);

        assertInstanceOf(RuleParseResult.Accepted.class, result,
                "Parse failed: " + (result instanceof RuleParseResult.Rejected r ? r.diagnostics() : ""));
        var tree = ((RuleParseResult.Accepted) result).tree();

        assertEquals(1, tree.actions().size());
        assertEquals(ActionMode.COMPILED, tree.actionMode());
        assertInstanceOf(ActionResolution.Compiled.class, tree.actions().get(0));

        var firingResult = FiringAnalysis.of(tree);
        var target = new DroolsTarget("test.pkg", false);
        var plan = DrlPlanner.plan(tree, firingResult, target, billing);

        assertFalse(plan.consequences().isEmpty());
        assertTrue(plan.consequences().get(0).contains("flag"));
    }
}
