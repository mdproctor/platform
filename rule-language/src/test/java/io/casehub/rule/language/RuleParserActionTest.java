package io.casehub.rule.language;

import io.casehub.rule.language.api.ActionId;
import io.casehub.rule.language.api.ActionMode;
import io.casehub.rule.language.api.ActionResolver;
import io.casehub.rule.language.api.ModelDescriptor;
import io.casehub.rule.language.api.TypeId;
import io.casehub.rule.language.api.tree.ActionResolution;
import io.casehub.rule.language.testmodel.Customer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class RuleParserActionTest {

    static final TypeId CUSTOMER_TYPE = new TypeId("billing", "Customer");
    static ModelDescriptor billing;

    @BeforeAll
    static void setup() {
        billing = new ReflectionModelProvider().build("billing", Customer.class);
    }

    @Test
    void compiled_action_resolved_from_registry() {
        var actionRegistry = new ActionRegistry();
        actionRegistry.register(new ActionForm(
                new ActionId("flag"), "flag <Customer>",
                Map.of("target", CUSTOMER_TYPE)));

        var parser = new RuleParser(billing, actionRegistry);
        var result = parser.parseRule("""
                Rule: flag-overdue
                When all of the following hold:
                - the customer's credit score is greater than 500
                then:
                - flag the customer
                """);

        assertInstanceOf(RuleParseResult.Accepted.class, result,
                "Parse failed: " + (result instanceof RuleParseResult.Rejected r ? r.diagnostics() : ""));
        var tree = ((RuleParseResult.Accepted) result).tree();
        assertEquals(1, tree.actions().size());
        assertInstanceOf(ActionResolution.Compiled.class, tree.actions().get(0));
        assertEquals(ActionMode.COMPILED, tree.actionMode());
    }

    @Test
    void unresolvable_compiled_action_produces_diagnostic() {
        var actionRegistry = new ActionRegistry();
        var parser = new RuleParser(billing, actionRegistry);
        var result = parser.parseRule("""
                Rule: bad-action
                When all of the following hold:
                - the customer's credit score is greater than 500
                then:
                - do something unknown
                """);

        assertInstanceOf(RuleParseResult.Rejected.class, result);
        var rejected = (RuleParseResult.Rejected) result;
        assertTrue(rejected.diagnostics().stream()
                .anyMatch(d -> d.reason() == RuleDiagnosticReason.ACTION_NOT_RESOLVED));
    }

    @Test
    void mcp_normalised_resolves_through_action_resolver() {
        var resolver = (ActionResolver) (text, scope) ->
                new ActionResolution.McpNormalised("household_toggleLight",
                        Map.of("roomId", "$0"), text);

        var parser = new RuleParser(billing, new ActionRegistry(), resolver);
        var result = parser.parseRule("""
                Rule: lights-on
                action-mode: mcp-normalised
                When all of the following hold:
                - the customer's credit score is greater than 500
                then:
                - turn on the lights in the room
                """);

        assertInstanceOf(RuleParseResult.Accepted.class, result,
                "Parse failed: " + (result instanceof RuleParseResult.Rejected r ? r.diagnostics() : ""));
        var tree = ((RuleParseResult.Accepted) result).tree();
        assertEquals(1, tree.actions().size());
        assertInstanceOf(ActionResolution.McpNormalised.class, tree.actions().get(0));
        assertEquals(ActionMode.MCP_NORMALISED, tree.actionMode());
        var mcp = (ActionResolution.McpNormalised) tree.actions().get(0);
        assertEquals("household_toggleLight", mcp.toolName());
    }

    @Test
    void mcp_normalised_without_resolver_rejects() {
        var parser = new RuleParser(billing, new ActionRegistry());
        var result = parser.parseRule("""
                Rule: no-resolver
                action-mode: mcp-normalised
                When all of the following hold:
                - the customer's credit score is greater than 500
                then:
                - turn on the lights
                """);

        assertInstanceOf(RuleParseResult.Rejected.class, result);
        var rejected = (RuleParseResult.Rejected) result;
        assertTrue(rejected.diagnostics().stream()
                .anyMatch(d -> d.reason() == RuleDiagnosticReason.ACTION_NOT_RESOLVED));
    }

    @Test
    void rule_with_no_then_lines_has_empty_actions() {
        var parser = new RuleParser(billing, new ActionRegistry());
        var result = parser.parseRule("""
                Rule: no-action
                When all of the following hold:
                - the customer's credit score is greater than 500
                then:
                """);

        assertInstanceOf(RuleParseResult.Accepted.class, result,
                "Parse failed: " + (result instanceof RuleParseResult.Rejected r ? r.diagnostics() : ""));
        var tree = ((RuleParseResult.Accepted) result).tree();
        assertTrue(tree.actions().isEmpty());
    }
}
